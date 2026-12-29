package com.mockinvestment.security.domain.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockinvestment.security.domain.auth.entity.RefreshToken;
import com.mockinvestment.security.domain.auth.repository.RefreshTokenRepository;
import com.mockinvestment.security.domain.auth.service.RefreshTokenService;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletHistoryRepository;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletRepository;
import com.mockinvestment.security.domain.user.entity.User;
import com.mockinvestment.security.domain.user.repository.UserRepository;
import com.mockinvestment.security.global.jwt.JwtProvider;
import com.mockinvestment.security.support.IntegrationTest;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 로그인 API 와 JWT 필터 통합 테스트: 가입 → 로그인 → 받은 토큰으로 보호된 API 호출까지 실제 MySQL 로 확인.
 */
@AutoConfigureMockMvc
class LoginIntegrationTest extends IntegrationTest {

    private static final String EMAIL = "login@test.com";
    private static final String PASSWORD = "password123";

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired UserRepository userRepository;
    @Autowired CashWalletRepository cashWalletRepository;
    @Autowired CashWalletHistoryRepository historyRepository;
    @Autowired RefreshTokenRepository refreshTokenRepository;
    @Autowired JwtProvider jwtProvider;
    @Value("${jwt.secret}") String jwtSecret;

    @BeforeEach
    void setUp() throws Exception {
        refreshTokenRepository.deleteAll();
        historyRepository.deleteAll();
        cashWalletRepository.deleteAll();
        userRepository.deleteAll();

        mockMvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "%s", "investment_style": "LONG_TERM"}
                                """.formatted(EMAIL, PASSWORD)))
                .andExpect(status().isCreated());
    }

    private static String loginJson(String email, String password) {
        return """
                {"email": "%s", "password": "%s"}
                """.formatted(email, password);
    }

    private JsonNode login() throws Exception {
        String body = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(EMAIL, PASSWORD)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    @Test
    void 로그인하면_access_token과_refresh_token을_받는다() throws Exception {
        JsonNode tokens = login();
        User user = userRepository.findByEmail(EMAIL).orElseThrow();

        assertThat(tokens.get("token_type").asText()).isEqualTo("Bearer");
        assertThat(tokens.get("expires_in").asLong()).isEqualTo(300);
        assertThat(jwtProvider.parseUserId(tokens.get("access_token").asText())).contains(user.getId());
        assertThat(tokens.get("refresh_token").asText()).hasSize(43); // 32바이트 URL-safe Base64, 패딩 없음
    }

    @Test
    void refresh_token은_원문이_아니라_해시로_저장되고_7일_뒤_만료된다() throws Exception {
        String refreshToken = login().get("refresh_token").asText();
        User user = userRepository.findByEmail(EMAIL).orElseThrow();

        List<RefreshToken> saved = refreshTokenRepository.findByUserId(user.getId());
        assertThat(saved).hasSize(1);
        RefreshToken token = saved.get(0);
        assertThat(token.getTokenHash()).isNotEqualTo(refreshToken).isEqualTo(RefreshTokenService.hash(refreshToken));
        assertThat(token.getUsedAt()).isNull();
        assertThat(token.getExpiresAt()).isBetween(
                LocalDateTime.now().plusDays(7).minusMinutes(1), LocalDateTime.now().plusDays(7).plusMinutes(1));
    }

    @Test
    void 로그인할_때마다_refresh_token이_새로_발급된다() throws Exception {
        String first = login().get("refresh_token").asText();
        String second = login().get("refresh_token").asText();

        assertThat(first).isNotEqualTo(second);
        assertThat(refreshTokenRepository.count()).isEqualTo(2); // 기기 여러 대에서 로그인할 수 있다
    }

    @Test
    void 비밀번호가_틀리면_401() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(EMAIL, "wrong-password")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("401"))
                .andExpect(jsonPath("$.message").value("invalid email or password"));

        assertThat(refreshTokenRepository.count()).isZero();
    }

    @Test
    void 가입하지_않은_이메일도_비밀번호가_틀린_것과_같은_401() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("nobody@test.com", PASSWORD)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("invalid email or password"));
    }

    @Test
    void 이메일이_비어_있으면_400() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson("", PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("400"));
    }

    @Test
    void access_token으로_보호된_API를_호출하면_200() throws Exception {
        String accessToken = login().get("access_token").asText();

        mockMvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(EMAIL))
                .andExpect(jsonPath("$.investment_style").value("LONG_TERM"))
                .andExpect(jsonPath("$.user_id").isNumber());
    }

    @Test
    void 토큰이_없으면_401() throws Exception {
        mockMvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("unauthorized"));
    }

    @Test
    void 만료된_토큰은_401() throws Exception {
        Long userId = userRepository.findByEmail(EMAIL).orElseThrow().getId();
        SecretKey key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(jwtSecret));
        String expired = Jwts.builder()
                .subject(String.valueOf(userId))
                .expiration(Date.from(Instant.now().minusSeconds(1)))
                .signWith(key)
                .compact();

        mockMvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 다른_키로_서명한_토큰은_401() throws Exception {
        Long userId = userRepository.findByEmail(EMAIL).orElseThrow().getId();
        SecretKey otherKey = Keys.hmacShaKeyFor("another-secret-key-that-is-not-the-server-key!!".getBytes());
        String forged = Jwts.builder()
                .subject(String.valueOf(userId))
                .expiration(Date.from(Instant.now().plusSeconds(300)))
                .signWith(otherKey)
                .compact();

        mockMvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + forged))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refresh_token을_access_token_자리에_넣으면_401() throws Exception {
        String refreshToken = login().get("refresh_token").asText();

        mockMvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + refreshToken))
                .andExpect(status().isUnauthorized());
    }
}
