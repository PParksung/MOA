package com.mockinvestment.security.domain.user.controller;

import com.mockinvestment.security.domain.auth.dto.LoginRequest;
import com.mockinvestment.security.domain.auth.dto.ReissueRequest;
import com.mockinvestment.security.domain.auth.dto.TokenResponse;
import com.mockinvestment.security.domain.auth.service.AuthService;
import com.mockinvestment.security.domain.user.dto.SignupRequest;
import com.mockinvestment.security.domain.user.dto.SignupResponse;
import com.mockinvestment.security.domain.user.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 인증 관련 API. /api/v1/auth/** 는 SecurityConfig 에서 permitAll.
 */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserService userService;
    private final AuthService authService;

    /**
     * 회원가입. 성공 시 201 Created + { "user_id": n }
     * 400 유효성 오류 / 409 이메일 중복
     */
    @PostMapping("/signup")
    public ResponseEntity<SignupResponse> signup(@Valid @RequestBody SignupRequest request) {
        Long userId = userService.signup(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(new SignupResponse(userId));
    }

    /**
     * 로그인. 성공 시 200 + { access_token, refresh_token, token_type, expires_in }
     * 400 유효성 오류 / 401 이메일 또는 비밀번호 불일치
     */
    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    /**
     * 토큰 재발급. 성공 시 200 + 새 access_token, refresh_token (이전 refresh token 은 더 못 쓴다)
     * 400 유효성 오류 / 401 없는 토큰·만료·이미 쓴 토큰
     */
    @PostMapping("/reissue")
    public TokenResponse reissue(@Valid @RequestBody ReissueRequest request) {
        return authService.reissue(request);
    }
}
