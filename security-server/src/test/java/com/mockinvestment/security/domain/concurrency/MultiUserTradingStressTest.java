package com.mockinvestment.security.domain.concurrency;

import com.mockinvestment.security.domain.cashwallet.entity.CashWallet;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletRepository;
import com.mockinvestment.security.domain.order.entity.Order;
import com.mockinvestment.security.domain.order.entity.OrderStatus;
import com.mockinvestment.security.domain.order.repository.OrderRepository;
import com.mockinvestment.security.domain.order.service.OrderReleaseService;
import com.mockinvestment.security.domain.reconciliation.ReconciliationService;
import com.mockinvestment.security.domain.stockwallet.repository.StockWalletRepository;
import com.mockinvestment.security.domain.user.repository.UserRepository;
import com.mockinvestment.security.support.TradingTestSupport;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 여러 사용자가 주문 접수, 체결, 같은 체결의 재전송, 같은 주문의 재전송, 주문 취소를 뒤섞어 동시에 보낸다.
 * 요청마다 무엇이 성공할지는 순서에 따라 달라지므로 개별 응답을 단정하지 않는다. 대신 끝난 뒤의 장부가
 * 한 치도 어긋나지 않는지를 본다 (대사 + 사용자별 합계).
 */
class MultiUserTradingStressTest extends TradingTestSupport {

    private static final int USERS = 6;
    private static final int ORDERS_PER_USER = 8;
    private static final long PRICE = 70_000;
    private static final long QUANTITY = 10;

    @Autowired UserRepository userRepository;
    @Autowired CashWalletRepository cashWalletRepository;
    @Autowired StockWalletRepository stockWalletRepository;
    @Autowired OrderRepository orderRepository;
    @Autowired OrderReleaseService orderReleaseService;

    @RepeatedTest(3)
    void 여러_사용자의_주문과_체결과_취소가_뒤섞여도_장부가_맞는다() throws Exception {
        Random random = new Random();
        List<String> tokens = new ArrayList<>();
        List<Long> userIds = new ArrayList<>();
        for (int u = 0; u < USERS; u++) {
            String email = "stress" + u + "@test.com";
            tokens.add(signupAndLogin(email));
            userIds.add(userRepository.findByEmail(email).orElseThrow().getId());
        }

        // 1단계: 사용자마다 주문을 동시에 넣는다. 주문마다 같은 키로 두 번씩 보낸다 (응답을 못 받은 재시도)
        List<Callable<Integer>> placing = new ArrayList<>();
        for (int u = 0; u < USERS; u++) {
            String token = tokens.get(u);
            for (int o = 0; o < ORDERS_PER_USER; o++) {
                String key = UUID.randomUUID().toString();
                placing.add(() -> buy(token, key, PRICE, QUANTITY).andReturn().getResponse().getStatus());
                placing.add(() -> buy(token, key, PRICE, QUANTITY).andReturn().getResponse().getStatus());
            }
        }
        Collections.shuffle(placing, random);
        List<Integer> placed = runAtOnce(placing);
        assertThat(placed).allMatch(s -> s == 201 || s == 200);
        assertThat(placed.stream().filter(s -> s == 201).count()).isEqualTo((long) USERS * ORDERS_PER_USER);

        List<Order> orders = orderRepository.findAll();
        assertThat(orders).hasSize(USERS * ORDERS_PER_USER);

        // 2단계: 주문마다 체결 4건(수량 합계 12 > 주문 수량 10, 각 체결은 두 번씩 전송)과 취소 1건을 뒤섞어 동시에 보낸다
        List<Callable<Integer>> trading = new ArrayList<>();
        for (Order order : orders) {
            Long orderId = order.getId();
            for (long quantity : new long[]{5, 3, 2, 2}) {
                String executionId = UUID.randomUUID().toString();
                long price = PRICE - 100 * random.nextInt(3); // 지정가 이하의 체결가
                trading.add(() -> execute(executionId, orderId, price, quantity).andReturn().getResponse().getStatus());
                trading.add(() -> execute(executionId, orderId, price, quantity).andReturn().getResponse().getStatus());
            }
            if (orderId % 2 == 0) {
                trading.add(() -> orderReleaseService.release(orderId) ? 1 : 0);
            }
        }
        // 그 사이에 새 주문도 계속 들어온다
        for (String token : tokens) {
            for (int i = 0; i < 3; i++) {
                trading.add(() -> buy(token, UUID.randomUUID().toString(), PRICE, 1).andReturn().getResponse().getStatus());
            }
        }
        Collections.shuffle(trading, random);
        List<Integer> results = runAtOnce(trading);

        // 서버 오류나 잠금 실패 없이 전부 정해진 응답으로 끝난다 (201 반영, 200 재전송, 409 받을 수 없는 체결, 1/0 취소 결과)
        assertThat(results).allMatch(s -> s == 201 || s == 200 || s == 409 || s == 1 || s == 0);

        // 3단계: 장부 확인
        ReconciliationService.Report report = reconciliationService.check();
        assertThat(report.mismatches()).isEmpty();

        for (Long userId : userIds) {
            CashWallet wallet = cashWalletRepository.findByUserId(userId).orElseThrow();
            List<Order> mine = orderRepository.findByUserId(userId);
            long filled = mine.stream().mapToLong(Order::getFilledQuantity).sum();
            long held = stockWalletRepository.findAll().stream()
                    .filter(w -> w.getUserId().equals(userId)).mapToLong(w -> w.getQuantity()).sum();

            assertThat(held).isEqualTo(filled);                             // 체결된 만큼만 주식이 있다
            assertThat(wallet.getBalance()).isBetween(0L, INITIAL);         // 돈이 생기지도, 음수가 되지도 않는다
            assertThat(wallet.getTiedBalance()).isBetween(0L, wallet.getBalance());
            for (Order order : mine) {
                assertThat(order.getFilledQuantity()).isLessThanOrEqualTo(order.getQuantity()); // 초과 체결 없음
                if (order.getStatus() == OrderStatus.FILLED) {
                    assertThat(order.getFilledQuantity()).isEqualTo(order.getQuantity());
                }
            }
        }
        // 이번 실행에서 실제로 체결과 취소가 둘 다 일어났는지 (한쪽만 일어났다면 섞인 상황을 검증한 게 아니다)
        List<Order> after = orderRepository.findAll();
        assertThat(after).anyMatch(o -> o.getStatus() == OrderStatus.FILLED);
        assertThat(after).anyMatch(o -> o.getStatus() == OrderStatus.CANCELLED);
    }
}
