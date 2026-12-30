package com.mockinvestment.security.domain.auth.service;

import com.mockinvestment.security.domain.auth.dto.LoginRequest;
import com.mockinvestment.security.domain.auth.dto.ReissueRequest;
import com.mockinvestment.security.domain.auth.dto.TokenResponse;
import com.mockinvestment.security.domain.user.entity.User;
import com.mockinvestment.security.domain.user.repository.UserRepository;
import com.mockinvestment.security.global.exception.BusinessException;
import com.mockinvestment.security.global.exception.ErrorCode;
import com.mockinvestment.security.global.jwt.JwtProvider;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtProvider jwtProvider;
    private final RefreshTokenService refreshTokenService;

    /** 없는 이메일일 때도 BCrypt 비교를 한 번 돌리기 위한 해시 (아래 login 주석 참고) */
    private final String dummyHash;

    public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder,
                       JwtProvider jwtProvider, RefreshTokenService refreshTokenService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtProvider = jwtProvider;
        this.refreshTokenService = refreshTokenService;
        this.dummyHash = passwordEncoder.encode("dummy-password-for-timing");
    }

    /**
     * 로그인. 이메일이 없든 비밀번호가 틀리든 같은 401 을 돌려준다 (가입된 이메일인지 알려주지 않는다).
     * 이메일이 없으면 BCrypt 비교를 건너뛰어 응답이 훨씬 빨라지므로, 응답 시간으로 가입 여부를
     * 구분할 수 없게 더미 해시와 한 번 비교한다.
     */
    @Transactional
    public TokenResponse login(LoginRequest request) {
        Optional<User> user = userRepository.findByEmail(request.email());
        String hash = user.map(User::getPassword).orElse(dummyHash);
        boolean matches = passwordEncoder.matches(request.password(), hash);
        if (user.isEmpty() || !matches) {
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }

        return issueTokens(user.get().getId());
    }

    /**
     * 토큰 재발급 (Refresh Token Rotation). 받은 refresh token 은 사용 처리하고 access·refresh 를 모두 새로 준다.
     * noRollbackFor 이유는 RefreshTokenService.consume 참고.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public TokenResponse reissue(ReissueRequest request) {
        return issueTokens(refreshTokenService.consume(request.refreshToken()));
    }

    private TokenResponse issueTokens(Long userId) {
        return new TokenResponse(
                jwtProvider.createAccessToken(userId),
                refreshTokenService.issue(userId),
                "Bearer",
                jwtProvider.accessExpirationSeconds());
    }
}
