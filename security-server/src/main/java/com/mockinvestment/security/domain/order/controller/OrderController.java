package com.mockinvestment.security.domain.order.controller;

import com.mockinvestment.security.domain.order.dto.BuyOrderRequest;
import com.mockinvestment.security.domain.order.dto.OrderResponse;
import com.mockinvestment.security.domain.order.entity.OrderStatus;
import com.mockinvestment.security.domain.order.service.OrderService;
import com.mockinvestment.security.domain.order.service.OrderSubmissionService;
import com.mockinvestment.security.global.lock.DeadlockRetry;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;
    private final OrderSubmissionService orderSubmissionService;
    private final DeadlockRetry deadlockRetry;

    /**
     * 매수 주문 접수 (지정가). Idempotency-Key 헤더 필수.
     * 접수(DB 커밋)가 끝난 뒤 exchange-server 대기열에 전달한다. 전달이 안 돼도 접수는 성공이고 뒤에서 재전송한다.
     * 201 새로 접수 / 200 같은 키로 이미 접수된 주문을 다시 돌려줌
     * 400 유효성·호가 단위·키 누락 / 404 없는 종목 / 409 잔액 부족·같은 키에 다른 내용
     * 503 계좌 잠금을 제한 시간 안에 얻지 못함 (같은 키로 다시 보내면 된다)
     */
    @PostMapping("/buy")
    public ResponseEntity<OrderResponse> buy(@AuthenticationPrincipal Long userId,
                                             @RequestHeader("Idempotency-Key") String idempotencyKey,
                                             @Valid @RequestBody BuyOrderRequest request) {
        OrderService.Result result = deadlockRetry.run("placeBuyOrder",
                () -> orderService.placeBuyOrder(userId, idempotencyKey, request));
        if (!result.created()) {
            return ResponseEntity.ok(result.order());
        }
        OrderStatus status = orderSubmissionService.submit(result.order().orderId());
        return ResponseEntity.status(HttpStatus.CREATED).body(result.order().withStatus(status));
    }
}
