package com.mockinvestment.exchange.execution;

/** 연결 실패, 시간 초과, 5xx, 인증 실패(키 설정 오류). 나중에 다시 보낸다 */
public class SecurityUnavailableException extends RuntimeException {
    public SecurityUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
