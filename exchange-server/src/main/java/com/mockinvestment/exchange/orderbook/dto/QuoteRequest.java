package com.mockinvestment.exchange.orderbook.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * 실제 시장의 최우선 호가 1건.
 * ask(매도 1호가)는 유저의 매수 주문을, bid(매수 1호가)는 유저의 매도 주문을 체결시킨다.
 */
public record QuoteRequest(
        @NotNull Long stockId,
        @NotNull @Positive Long askPrice,
        @NotNull @PositiveOrZero Long askQuantity,
        @NotNull @Positive Long bidPrice,
        @NotNull @PositiveOrZero Long bidQuantity
) {
}
