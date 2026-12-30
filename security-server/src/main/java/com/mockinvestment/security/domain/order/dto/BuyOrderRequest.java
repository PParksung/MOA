package com.mockinvestment.security.domain.order.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** 매수 주문 요청 (지정가). 호가 단위와 잔액은 서비스에서 검사한다 */
public record BuyOrderRequest(
        @NotBlank String stockCode,
        @NotNull @Positive Long price,
        @NotNull @Positive Long quantity
) {
}
