package com.mockinvestment.security.domain.auth.dto;

/** 응답 필드는 Jackson 전역 설정으로 snake_case: access_token, refresh_token, token_type, expires_in(초) */
public record TokenResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresIn
) {
}
