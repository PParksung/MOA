package com.mockinvestment.security.domain.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockinvestment.security.domain.auth.entity.RefreshToken;
import com.mockinvestment.security.domain.auth.repository.RefreshTokenRepository;
import com.mockinvestment.security.domain.auth.service.RefreshTokenService;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletHistoryRepository;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletRepository;
import com.mockinvestment.security.domain.user.repository.UserRepository;
import com.mockinvestment.security.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 토큰 재발급(Refresh Token Rotation) 통합 테스트.
 * 한 번 쓴 토큰은 다시 못 쓰고, 다시 오면 그 사용자의 토큰을 전부 무효화하는지 실제 MySQL 로 확인한다.
 */
@AutoConfigureMockMvc
class ReissueIntegrationTest extends IntegrationTest {

    private static final String EMAIL = "reissue@test.com";
    private static final String PASSWORD = "password123";

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired UserRepository userRepository;
    @Autowired CashWalletRepository cashWalletRepository;
    @Autowired CashWalletHistoryRepository historyRepository;
    @Autowired RefreshTokenRepository refreshTokenRepository;

    private Long userId;

    @BeforeEach
    void setUp() throws Exception {
        refreshTokenRepository.deleteAll();
        historyRepository.deleteAll();
        cashWalletRepository.deleteAll();
        userRepository.deleteAll();

        mockMvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "%s", "investment_style": "SHORT_TERM"}
                                """.formatted(EMAIL, PASSWORD)))
                .andExpect(status().isCreated());
        userId = userRepository.findByEmail(EMAIL).orElseThrow().getId();
    }

    private JsonNode login() throws Exception {
        String body = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "%s"}
                                """.formatted(EMAIL, PASSWORD)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private ResultActions reissue(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/reissue")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"refresh_token": "%s"}
                        """.formatted(refreshToken)));
    }

    private JsonNode reissueOk(String refreshToken) throws Exception {
        return objectMapper.readTree(reissue(refreshToken)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void 재발급하면_새_토큰_두_개를_받고_이전_refresh_token은_사용_처리된다() throws Exception {
        String oldRefresh = login().get("refresh_token").asText();

        JsonNode tokens = reissueOk(oldRefresh);
        String newRefresh = tokens.get("refresh_token").asText();

        assertThat(newRefresh).isNotEqualTo(oldRefresh);
        mockMvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + tokens.get("access_token").asText()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(EMAIL));

        RefreshToken old = refreshTokenRepository.findByTokenHash(RefreshTokenService.hash(oldRefresh)).orElseThrow();
        RefreshToken fresh = refreshTokenRepository.findByTokenHash(RefreshTokenService.hash(newRefresh)).orElseThrow();
        assertThat(old.getUsedAt()).isNotNull();
        assertThat(fresh.getUsedAt()).isNull();
    }

    @Test
    void 새로_받은_refresh_token으로_계속_재발급할_수_있다() throws Exception {
        String token = login().get("refresh_token").asText();
        for (int i = 0; i < 3; i++) {
            token = reissueOk(token).get("refresh_token").asText();
        }
        assertThat(refreshTokenRepository.findByUserId(userId)).hasSize(4); // 로그인 1 + 재발급 3
    }

    @Test
    void 이미_쓴_refresh_token이_다시_오면_401이고_그_사용자의_토큰이_전부_무효화된다() throws Exception {
        String stolen = login().get("refresh_token").asText();
        String otherDevice = login().get("refresh_token").asText();
        String rotated = reissueOk(stolen).get("refresh_token").asText();

        // 이미 쓴 토큰 재사용 = 탈취 신호
        reissue(stolen)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("invalid refresh token"));

        // 401 을 돌려줬어도 삭제는 커밋돼 있어야 한다
        assertThat(refreshTokenRepository.findByUserId(userId)).isEmpty();
        reissue(rotated).andExpect(status().isUnauthorized());      // 정상 교체로 받은 토큰도
        reissue(otherDevice).andExpect(status().isUnauthorized());  // 다른 기기의 토큰도 못 쓴다

        // 다시 로그인하면 정상
        reissueOk(login().get("refresh_token").asText());
    }

    @Test
    void 같은_refresh_token으로_동시에_재발급하면_하나만_성공한다() throws Exception {
        String refreshToken = login().get("refresh_token").asText();
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);

        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Callable<Integer> call = () -> {
                start.await(); // 전부 준비된 뒤 한꺼번에 출발
                return reissue(refreshToken).andReturn().getResponse().getStatus();
            };
            results.add(pool.submit(call));
        }
        start.countDown();

        int ok = 0;
        int unauthorized = 0;
        for (Future<Integer> result : results) {
            int status = result.get();
            if (status == 200) ok++;
            else if (status == 401) unauthorized++;
        }
        pool.shutdown();

        assertThat(ok).isEqualTo(1);
        assertThat(unauthorized).isEqualTo(threads - 1);
        // 진 요청들이 재사용으로 판정돼 전부 무효화한다. 이긴 요청이 받은 토큰도 예외가 아니다
        assertThat(refreshTokenRepository.findByUserId(userId)).isEmpty();
    }

    @Test
    void 저장된_적_없는_refresh_token은_401() throws Exception {
        login();
        reissue("not-a-real-token")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("401"));
        assertThat(refreshTokenRepository.findByUserId(userId)).hasSize(1); // 남의 토큰을 지우지 않는다
    }

    @Test
    void 만료된_refresh_token은_401이고_다른_토큰은_그대로다() throws Exception {
        String valid = login().get("refresh_token").asText();
        String expired = "expired-token-value";
        LocalDateTime now = LocalDateTime.now();
        refreshTokenRepository.save(RefreshToken.issue(
                userId, RefreshTokenService.hash(expired), now.minusDays(8), now.minusDays(1)));

        reissue(expired).andExpect(status().isUnauthorized());

        reissueOk(valid); // 만료는 탈취 신호가 아니므로 전체 무효화하지 않는다
    }

    @Test
    void refresh_token이_비어_있으면_400() throws Exception {
        reissue("")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("400"));
    }

    @Test
    void access_token을_refresh_token_자리에_넣으면_401() throws Exception {
        reissue(login().get("access_token").asText()).andExpect(status().isUnauthorized());
    }
}
