package com.mockinvestment.exchange.orderbook.dto;

/** 체결 1건. execution_id 는 security-server 가 중복 반영을 막는 데 쓴다 */
public record Execution(String executionId, Long orderId, Side side, long price, long quantity) {
}
