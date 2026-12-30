package com.mockinvestment.security.domain.order.controller;

import com.mockinvestment.security.domain.order.dto.BuyOrderRequest;
import com.mockinvestment.security.domain.order.dto.OrderResponse;
import com.mockinvestment.security.domain.order.service.OrderService;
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

    /**
     * 매수 주문 접수 (지정가). Idempotency-Key 헤더 필수.
     * 201 새로 접수 / 200 같은 키로 이미 접수된 주문을 다시 돌려줌
     * 400 유효성·호가 단위·키 누락 / 404 없는 종목 / 409 잔액 부족·같은 키에 다른 내용
     */
    @PostMapping("/buy")
    public ResponseEntity<OrderResponse> buy(@AuthenticationPrincipal Long userId,
                                             @RequestHeader("Idempotency-Key") String idempotencyKey,
                                             @Valid @RequestBody BuyOrderRequest request) {
        OrderService.Result result = orderService.placeBuyOrder(userId, idempotencyKey, request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.order());
    }
}
