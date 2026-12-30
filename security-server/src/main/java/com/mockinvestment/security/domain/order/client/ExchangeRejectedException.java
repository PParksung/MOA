package com.mockinvestment.security.domain.order.client;

/** exchange-server 가 4xx 로 거부했다. 주문은 대기열에 없다 */
public class ExchangeRejectedException extends RuntimeException {
    public ExchangeRejectedException(String message) {
        super(message);
    }
}
