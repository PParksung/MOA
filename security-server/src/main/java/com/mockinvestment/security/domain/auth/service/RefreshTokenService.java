package com.mockinvestment.security.domain.auth.service;

import com.mockinvestment.security.domain.auth.entity.RefreshToken;
import com.mockinvestment.security.domain.auth.repository.RefreshTokenRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Refresh token 발급.
 * - 토큰은 SecureRandom 32바이트(256bit)를 URL-safe Base64 로 인코딩한 문자열. 내용이 없는 랜덤값이라
 *   서버가 저장한 해시와 대조해야만 유효하고, 서버에서 폐기할 수 있다.
 * - 저장은 SHA-256 해시. 비밀번호와 달리 입력이 256bit 랜덤이라 느린 해시(BCrypt)가 필요 없고,
 *   해시로 바로 조회해야 하므로 salt 없는 결정적 해시를 쓴다.
 */
@Service
public class RefreshTokenService {

    private static final int TOKEN_BYTES = 32;

    private final RefreshTokenRepository refreshTokenRepository;
    private final Duration refreshExpiration;
    private final SecureRandom random = new SecureRandom();

    public RefreshTokenService(RefreshTokenRepository refreshTokenRepository,
                               @Value("${jwt.refresh-expiration}") long refreshExpirationMs) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.refreshExpiration = Duration.ofMillis(refreshExpirationMs);
    }

    /** 새 refresh token 을 저장하고 원문을 돌려준다. 원문은 이 반환값으로만 존재한다 */
    @Transactional
    public String issue(Long userId) {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        LocalDateTime now = LocalDateTime.now();
        refreshTokenRepository.save(RefreshToken.issue(userId, hash(token), now, now.plus(refreshExpiration)));
        return token;
    }

    public static String hash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e); // 모든 JVM 이 필수로 제공한다
        }
    }
}
