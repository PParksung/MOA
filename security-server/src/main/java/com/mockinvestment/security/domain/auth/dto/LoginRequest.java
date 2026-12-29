package com.mockinvestment.security.domain.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** 로그인 요청. 형식 검사는 가입 때 끝났으므로 비어 있는지만 본다 */
public record LoginRequest(
        @NotBlank String email,
        @NotBlank String password
) {
}
