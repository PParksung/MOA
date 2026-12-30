package com.mockinvestment.exchange.orderbook.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** security-server 가 접수한 주문. order_id 는 security DB 의 orders.id */
public record AddOrderRequest(
        @NotNull Long orderId,
        @NotNull Long stockId,
        @NotNull Side side,
        @NotNull @Positive Long price,
        @NotNull @Positive Long quantity
) {
}
