package com.mockinvestment.exchange.orderbook.dto;

import java.util.List;

/** 대기 주문 현황. bids 는 비싼 가격부터, asks 는 싼 가격부터 */
public record OrderBookResponse(Long stockId, List<Level> bids, List<Level> asks) {

    public record Level(long price, long quantity, long orders) {
    }
}
