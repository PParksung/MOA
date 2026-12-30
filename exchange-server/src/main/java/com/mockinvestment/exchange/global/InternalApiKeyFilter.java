package com.mockinvestment.exchange.global;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 서버 간 호출 인증. X-Internal-Api-Key 가 설정값과 다르면 401 로 끊는다.
 * 이 서버에는 사용자 인증이 없고(외부 미노출) 모든 경로가 내부 호출이라, Spring Security 없이 필터 하나로 막는다.
 * 비교는 MessageDigest.isEqual (응답 시간으로 키를 추측하지 못하게 끝까지 비교).
 */
@Component
public class InternalApiKeyFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Internal-Api-Key";

    private final byte[] apiKey;

    public InternalApiKeyFilter(@Value("${internal.api-key}") String apiKey) {
        if (apiKey == null || apiKey.length() < 32) {
            throw new IllegalArgumentException("internal.api-key must be at least 32 characters");
        }
        this.apiKey = apiKey.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HEADER);
        if (header == null || !MessageDigest.isEqual(header.getBytes(StandardCharsets.UTF_8), apiKey)) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"code\":\"401\",\"message\":\"unauthorized\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
