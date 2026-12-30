package com.mockinvestment.security.global.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/**
 * 서버 간 호출 인증. /internal/** 요청의 X-Internal-Api-Key 가 설정값과 같으면 INTERNAL 권한을 준다.
 * 다르거나 없으면 아무것도 하지 않고 넘겨, 인가 단계에서 401(키 없음) 또는 403(사용자 토큰으로 접근)이 난다.
 * 비교는 MessageDigest.isEqual 로 한다. 문자열 equals 는 처음 다른 글자에서 멈춰 응답 시간으로 키를 추측할 수 있다.
 */
public class InternalApiKeyFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Internal-Api-Key";
    public static final String AUTHORITY = "INTERNAL";

    private final byte[] apiKey;

    public InternalApiKeyFilter(String apiKey) {
        if (apiKey == null || apiKey.length() < 32) {
            throw new IllegalArgumentException("internal.api-key must be at least 32 characters");
        }
        this.apiKey = apiKey.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/internal/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HEADER);
        if (header != null && MessageDigest.isEqual(header.getBytes(StandardCharsets.UTF_8), apiKey)) {
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                    "exchange-server", null, List.of(new SimpleGrantedAuthority(AUTHORITY))));
        }
        chain.doFilter(request, response);
    }
}
