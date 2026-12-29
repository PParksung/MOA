package com.mockinvestment.security.global.jwt;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Authorization: Bearer {access_token} 헤더를 검증해 인증 정보를 채운다.
 * 토큰이 없거나 잘못됐으면 아무것도 하지 않고 넘긴다. 보호된 경로라면 뒤의 인가 단계에서
 * AuthenticationEntryPoint 가 401 JSON 을 내려준다 (응답 형식을 한 곳에서만 만든다).
 * principal 은 사용자 id(Long). DB 조회 없이 토큰만으로 인증한다.
 *
 * @Component 로 등록하지 않는다. 빈으로 두면 스프링 부트가 서블릿 필터로도 등록해 요청마다 두 번 돈다.
 */
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER = "Bearer ";

    private final JwtProvider jwtProvider;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER)) {
            jwtProvider.parseUserId(header.substring(BEARER.length()))
                    .ifPresent(userId -> SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(userId, null, List.of())));
        }
        chain.doFilter(request, response);
    }
}
