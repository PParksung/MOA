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
    LOCK_NOT_ACQUIRED(HttpStatus.SERVICE_UNAVAILABLE, "temporarily unavailable, retry later"),
    INVALID_IDEMPOTENCY_KEY(HttpStatus.BAD_REQUEST, "Idempotency-Key: must be 1 to 64 characters"),
    INVALID_TICK_SIZE(HttpStatus.BAD_REQUEST, "price does not match tick size"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "unauthorized"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "forbidden"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "invalid email or password"),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "invalid refresh token"),
    CASH_WALLET_NOT_FOUND(HttpStatus.NOT_FOUND, "cash wallet not found"),
    STOCK_NOT_FOUND(HttpStatus.NOT_FOUND, "stock not found"),
    ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "order not found"),
    DUPLICATE_EMAIL(HttpStatus.CONFLICT, "email already exists"),
    INSUFFICIENT_BALANCE(HttpStatus.CONFLICT, "insufficient balance"),
    CASH_WALLET_NOT_ACTIVE(HttpStatus.CONFLICT, "cash wallet is not active"),
    ORDER_NOT_OPEN(HttpStatus.CONFLICT, "order is not open"),
    EXECUTION_EXCEEDS_REMAINING(HttpStatus.CONFLICT, "execution quantity exceeds remaining quantity"),
    EXECUTION_PRICE_ABOVE_LIMIT(HttpStatus.CONFLICT, "execution price is above the limit price"),
    EXECUTION_ID_REUSED(HttpStatus.CONFLICT, "execution id reused for a different order"),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT, "idempotency key reused with a different request"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "internal server error");

    private final HttpStatus status;
    private final String message;
}
