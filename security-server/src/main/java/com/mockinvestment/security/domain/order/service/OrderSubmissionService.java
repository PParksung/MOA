package com.mockinvestment.security.domain.order.service;

import com.mockinvestment.security.domain.order.client.ExchangeClient;
import com.mockinvestment.security.domain.order.client.ExchangeRejectedException;
import com.mockinvestment.security.domain.order.client.ExchangeUnavailableException;
import com.mockinvestment.security.domain.order.entity.Order;
import com.mockinvestment.security.domain.order.entity.OrderStatus;
import com.mockinvestment.security.domain.order.repository.OrderRepository;
import com.mockinvestment.security.global.lock.DeadlockRetry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 접수된 주문을 exchange-server 대기열에 전달한다.
 *
 * DB 트랜잭션 안에서 다른 서버를 부르지 않는다. 부르는 동안 계좌 잠금과 DB 커넥션을 붙잡게 되고,
 * 호출은 성공했는데 커밋이 실패하면 DB 에 없는 주문이 대기열에 남기 때문이다.
 * 그래서 "접수 커밋 → 전달" 순서로 하고, 그 사이에 실패한 주문은 orders.exchange_submitted_at 이 비어 있는 것으로 찾아 다시 보낸다.
 *
 *   전달 성공            → exchange_submitted_at 기록
 *   거부 (4xx)           → 대기열에 없는 것이 확실하므로 바로 취소 + 묶은 금액 해제
 *   응답 없음            → 들어갔는지 알 수 없다. 그대로 두고 주기 작업이 다시 보낸다 (같은 주문은 한 번만 들어간다)
 *   제한 시간 넘게 미전달 → 대기열에서 빼 달라고 요청해 응답을 받은 뒤에만 취소 + 해제.
 *                          응답을 못 받으면 금액을 풀지 않는다. 대기열에 남아 체결될 수 있는 주문의 돈을 풀면 안 된다
 */
@Slf4j
@Service
public class OrderSubmissionService {

    /** 방금 접수돼 요청 스레드가 전달 중인 주문은 건드리지 않는다 */
    private static final int RESUBMIT_MIN_AGE_SECONDS = 3;
    private static final List<OrderStatus> OPEN = List.of(OrderStatus.PENDING, OrderStatus.PARTIAL);

    private final OrderRepository orderRepository;
    private final OrderReleaseService orderReleaseService;
    private final ExchangeClient exchangeClient;
    private final DeadlockRetry deadlockRetry;
    private final long submitTimeoutSeconds;

    public OrderSubmissionService(OrderRepository orderRepository, OrderReleaseService orderReleaseService,
                                  ExchangeClient exchangeClient, DeadlockRetry deadlockRetry,
                                  @Value("${exchange.submit-timeout-seconds}") long submitTimeoutSeconds) {
        this.orderRepository = orderRepository;
        this.orderReleaseService = orderReleaseService;
        this.exchangeClient = exchangeClient;
        this.deadlockRetry = deadlockRetry;
        this.submitTimeoutSeconds = submitTimeoutSeconds;
    }

    /** 주문 1건 전달. 전달을 시도한 뒤의 주문 상태를 돌려준다 */
    public OrderStatus submit(Long orderId) {
        Order order = orderRepository.findById(orderId).orElseThrow();
        if (!order.isOpen() || order.isSubmitted()) {
            return order.getStatus();
        }
        try {
            exchangeClient.addOrder(order.getId(), order.getStockId(), order.getSide(), order.getPrice(), order.getQuantity());
            orderRepository.markSubmitted(orderId, LocalDateTime.now());
            return order.getStatus();
        } catch (ExchangeRejectedException e) {
            log.warn("order {} rejected by exchange, releasing: {}", orderId, e.getMessage());
            return release(orderId) ? OrderStatus.CANCELLED : currentStatus(orderId);
        } catch (ExchangeUnavailableException e) {
            log.warn("order {} not submitted, will retry: {}", orderId, e.getMessage());
            return order.getStatus();
        }
    }

    /** 미전달 주문을 다시 보내고, 제한 시간이 지난 주문은 취소한다 */
    @Scheduled(fixedDelayString = "${exchange.resubmit-delay-ms}")
    public void resubmitPending() {
        LocalDateTime now = LocalDateTime.now();
        List<Order> orders = orderRepository.findTop100ByStatusInAndExchangeSubmittedAtIsNullAndCreatedAtBeforeOrderByIdAsc(
                OPEN, now.minusSeconds(RESUBMIT_MIN_AGE_SECONDS));
        for (Order order : orders) {
            try {
                if (order.getCreatedAt().isBefore(now.minusSeconds(submitTimeoutSeconds))) {
                    giveUp(order.getId());
                } else {
                    submit(order.getId());
                }
            } catch (RuntimeException e) {
                log.error("resubmit failed for order {}", order.getId(), e); // 한 건이 실패해도 나머지는 계속한다
            }
        }
    }

    private void giveUp(Long orderId) {
        try {
            exchangeClient.cancelOrder(orderId);
        } catch (ExchangeUnavailableException e) {
            log.warn("order {} timed out but exchange is unavailable, keeping funds locked: {}", orderId, e.getMessage());
            return;
        }
        if (release(orderId)) {
            log.warn("order {} cancelled: not submitted to exchange within {}s", orderId, submitTimeoutSeconds);
        }
    }

    private boolean release(Long orderId) {
        return deadlockRetry.run("releaseOrder", () -> orderReleaseService.release(orderId));
    }

    private OrderStatus currentStatus(Long orderId) {
        return orderRepository.findById(orderId).orElseThrow().getStatus();
    }
}
