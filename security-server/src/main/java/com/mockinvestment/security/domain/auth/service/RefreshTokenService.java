package com.mockinvestment.security.domain.auth.service;

import com.mockinvestment.security.domain.auth.entity.RefreshToken;
import com.mockinvestment.security.domain.auth.repository.RefreshTokenRepository;
import com.mockinvestment.security.domain.user.repository.UserRepository;
import com.mockinvestment.security.global.exception.BusinessException;
import com.mockinvestment.security.global.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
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
 * Refresh token 발급과 교체(Rotation).
 * - 토큰은 SecureRandom 32바이트(256bit)를 URL-safe Base64 로 인코딩한 문자열. 내용이 없는 랜덤값이라
 *   서버가 저장한 해시와 대조해야만 유효하고, 서버에서 폐기할 수 있다.
 * - 저장은 SHA-256 해시. 비밀번호와 달리 입력이 256bit 랜덤이라 느린 해시(BCrypt)가 필요 없고,
 *   해시로 바로 조회해야 하므로 salt 없는 결정적 해시를 쓴다.
 */
@Slf4j
@Service
public class RefreshTokenService {

    private static final int TOKEN_BYTES = 32;

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final Duration refreshExpiration;
    private final SecureRandom random = new SecureRandom();

    public RefreshTokenService(RefreshTokenRepository refreshTokenRepository,
                               UserRepository userRepository,
                               @Value("${jwt.refresh-expiration}") long refreshExpirationMs) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.userRepository = userRepository;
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

    /**
     * 재발급에 쓰인 refresh token 을 검증하고 사용 처리한 뒤 사용자 id 를 돌려준다. 토큰은 한 번만 쓸 수 있다.
     * - 저장된 적 없는 토큰, 만료된 토큰 → 401
     * - 이미 쓴 토큰이 다시 옴 → 탈취 신호로 보고 그 사용자의 refresh token 을 전부 지운 뒤 401.
     *   정상 사용자와 공격자 중 누가 먼저 썼는지 서버는 알 수 없으므로 양쪽 모두 다시 로그인하게 한다.
     *   (이미 발급된 access token 은 서버에 없어 폐기할 수 없다. 수명 5분이 그 한계다)
     *
     * 사용자 행을 먼저 잠그는 이유: 같은 토큰으로 동시에 온 요청들이 각자 토큰 행(UPDATE)과 그 사용자의
     * 전체 토큰(DELETE)을 서로 다른 순서로 잠그다 데드락이 났다 (일부 요청이 401 대신 500). 토큰 행을 건드리기
     * 전에 사용자 행 하나를 먼저 잠그면 같은 사용자의 재발급은 한 번에 하나씩만 진행돼 순서가 엇갈릴 수 없다.
     *
     * noRollbackFor: 401 을 던지더라도 "전부 삭제"는 커밋돼야 한다. 기본 동작(런타임 예외 → 롤백)이면
     * 삭제가 취소돼 재사용 감지가 아무 효과도 없게 된다.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public Long consume(String token) {
        RefreshToken saved = refreshTokenRepository.findByTokenHash(hash(token))
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN));
        Long userId = saved.getUserId();
        userRepository.findByIdForUpdate(userId); // 위 조회는 잠금을 잡지 않는다. 여기서부터 사용자별로 한 줄
        LocalDateTime now = LocalDateTime.now();

        if (saved.getUsedAt() == null && saved.getExpiresAt().isBefore(now)) {
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }
        // 조회 시점에 이미 쓴 토큰이거나, 조회 후 UPDATE 사이에 다른 요청이 먼저 쓴 경우(0행)
        if (saved.getUsedAt() != null || refreshTokenRepository.markUsedIfUnused(saved.getId(), now) == 0) {
            int revoked = refreshTokenRepository.deleteAllByUserId(userId);
            log.warn("refresh token reuse detected. userId={}, revoked={}", userId, revoked);
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }
        return userId;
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
