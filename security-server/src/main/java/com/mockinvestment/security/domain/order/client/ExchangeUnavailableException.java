package com.mockinvestment.security.domain.order.client;

/** 연결 실패, 시간 초과, 5xx. 요청이 처리됐는지 알 수 없다 */
public class ExchangeUnavailableException extends RuntimeException {
    public ExchangeUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
