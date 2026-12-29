package com.mockinvestment.security.global.jwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

/**
 * Access token(JWT, HS256) 발급과 검증.
 * 토큰에는 사용자 id(sub)와 만료 시각만 넣는다. 서버에 저장하지 않으므로 수명을 5분으로 짧게 둔다.
 * Refresh token 은 JWT 가 아니라 서버가 저장·폐기하는 랜덤 문자열이다 (RefreshTokenService).
 */
@Component
public class JwtProvider {

    private final SecretKey key;
    private final long accessExpirationMs;

    public JwtProvider(@Value("${jwt.secret}") String base64Secret,
                       @Value("${jwt.access-expiration}") long accessExpirationMs) {
        // 키가 256bit 미만이면 여기서 WeakKeyException → 서버가 뜨지 않는다 (AES 키 검사와 같은 방식)
        this.key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(base64Secret));
        this.accessExpirationMs = accessExpirationMs;
    }

    public String createAccessToken(Long userId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusMillis(accessExpirationMs)))
                .signWith(key)
                .compact();
    }

    /** 응답의 expires_in (초) */
    public long accessExpirationSeconds() {
        return accessExpirationMs / 1000;
    }

    /**
     * 서명과 만료를 검증하고 사용자 id 를 돌려준다.
     * 서명 불일치·만료·형식 오류는 전부 "인증 안 됨"으로 같게 취급하므로 빈 값을 돌려준다.
     */
    public Optional<Long> parseUserId(String token) {
        try {
            Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
            return Optional.of(Long.valueOf(claims.getSubject()));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
