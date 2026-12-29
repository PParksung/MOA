package com.mockinvestment.security.domain.user.controller;

import com.mockinvestment.security.domain.user.dto.MeResponse;
import com.mockinvestment.security.domain.user.repository.UserRepository;
import com.mockinvestment.security.global.exception.BusinessException;
import com.mockinvestment.security.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 로그인한 사용자 본인 정보. 인증이 필요한 첫 API.
 * @AuthenticationPrincipal 로 받는 값은 JwtAuthenticationFilter 가 넣은 사용자 id.
 */
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
public class UserController {

    private final UserRepository userRepository;

    @GetMapping("/me")
    public MeResponse me(@AuthenticationPrincipal Long userId) {
        // 토큰은 유효한데 사용자가 없는 경우(탈퇴 등)는 인증 실패로 본다
        return userRepository.findById(userId)
                .map(MeResponse::from)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
    }
}
