package com.mockinvestment.exchange.orderbook.controller;

import com.mockinvestment.exchange.orderbook.dto.AddOrderRequest;
import com.mockinvestment.exchange.orderbook.dto.Execution;
import com.mockinvestment.exchange.orderbook.dto.OrderBookResponse;
import com.mockinvestment.exchange.orderbook.dto.QuoteRequest;
import com.mockinvestment.exchange.orderbook.service.OrderBookService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * exchange-server 는 외부에 노출하지 않는다. 모든 API 가 /internal/** 이고 X-Internal-Api-Key 로 인증한다.
 */
@RestController
@RequestMapping("/internal/v1")
@RequiredArgsConstructor
public class InternalOrderBookController {

    private final OrderBookService orderBookService;

    /** 주문을 대기열에 넣는다. 201 넣음 / 200 이미 있는 주문 */
    @PostMapping("/orders")
    public ResponseEntity<Map<String, Object>> add(@Valid @RequestBody AddOrderRequest request) {
        boolean added = orderBookService.add(request);
        return ResponseEntity.status(added ? HttpStatus.CREATED : HttpStatus.OK)
                .body(Map.of("order_id", request.orderId(), "added", added));
    }

    /** 주문을 대기열에서 뺀다. 200 빠진 잔량 / 404 대기열에 없는 주문 */
    @DeleteMapping("/orders/{orderId}")
    public ResponseEntity<Map<String, Object>> cancel(@PathVariable Long orderId) {
        long remaining = orderBookService.cancel(orderId);
        if (remaining < 0) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("code", "404", "message", "order not in order book"));
        }
        return ResponseEntity.ok(Map.of("order_id", orderId, "cancelled_quantity", remaining));
    }

    /** 시세 1건 반영. 이 시세로 체결된 목록을 돌려준다 (없으면 빈 배열). security-server 전달은 뒤에서 따로 한다 */
    @PostMapping("/quotes")
    public List<Execution> quote(@Valid @RequestBody QuoteRequest request) {
        return orderBookService.match(request);
    }

    @GetMapping("/orderbook/{stockId}")
    public OrderBookResponse orderBook(@PathVariable Long stockId) {
        return orderBookService.getOrderBook(stockId);
    }
}
