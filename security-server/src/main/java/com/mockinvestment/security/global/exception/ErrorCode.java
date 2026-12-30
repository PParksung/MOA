package com.mockinvestment.security.global.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * 비즈니스 에러 목록. 응답은 { "code": "409", "message": "email already exists" } 형식 (API 규칙).
 * code 는 HTTP 상태 코드 문자열, message 는 영어로 간결히.
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    INVALID_INPUT(HttpStatus.BAD_REQUEST, "invalid input"),
    INVALID_IDEMPOTENCY_KEY(HttpStatus.BAD_REQUEST, "Idempotency-Key: must be 1 to 64 characters"),
    INVALID_TICK_SIZE(HttpStatus.BAD_REQUEST, "price does not match tick size"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "unauthorized"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "invalid email or password"),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "invalid refresh token"),
    CASH_WALLET_NOT_FOUND(HttpStatus.NOT_FOUND, "cash wallet not found"),
    STOCK_NOT_FOUND(HttpStatus.NOT_FOUND, "stock not found"),
    DUPLICATE_EMAIL(HttpStatus.CONFLICT, "email already exists"),
    INSUFFICIENT_BALANCE(HttpStatus.CONFLICT, "insufficient balance"),
    CASH_WALLET_NOT_ACTIVE(HttpStatus.CONFLICT, "cash wallet is not active"),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT, "idempotency key reused with a different request"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "internal server error");

    private final HttpStatus status;
    private final String message;
}
