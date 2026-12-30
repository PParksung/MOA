package com.mockinvestment.security.domain.execution.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** exchange-server 가 보내는 체결 1건 */
public record ExecutionRequest(
        @NotBlank @Size(max = 64) String executionId,
        @NotNull Long orderId,
        @NotNull @Positive Long price,
        @NotNull @Positive Long quantity
) {
}
