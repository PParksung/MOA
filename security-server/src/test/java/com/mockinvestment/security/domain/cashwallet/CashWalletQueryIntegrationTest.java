package com.mockinvestment.security.domain.cashwallet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockinvestment.security.domain.auth.repository.RefreshTokenRepository;
import com.mockinvestment.security.domain.cashwallet.entity.CashTxType;
import com.mockinvestment.security.domain.cashwallet.entity.CashWallet;
import com.mockinvestment.security.domain.cashwallet.entity.CashWalletHistory;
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

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 현금 계좌 조회 API 통합 테스트: 잔액 조회, 거래내역 커서 페이징, 본인 계좌만 보이는지.
 */
@AutoConfigureMockMvc
class CashWalletQueryIntegrationTest extends IntegrationTest {

    private static final String PASSWORD = "password123";

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired UserRepository userRepository;
    @Autowired CashWalletRepository cashWalletRepository;
    @Autowired CashWalletHistoryRepository historyRepository;
    @Autowired RefreshTokenRepository refreshTokenRepository;

    @BeforeEach
    void cleanUp() {
        refreshTokenRepository.deleteAll();
        historyRepository.deleteAll();
        cashWalletRepository.deleteAll();
        userRepository.deleteAll();
    }

    /** 가입 후 로그인해 access token 을 돌려준다 */
    private String signupAndLogin(String email) throws Exception {
        mockMvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "%s", "investment_style": "SHORT_TERM"}
                                """.formatted(email, PASSWORD)))
                .andExpect(status().isCreated());
        String body = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "%s"}
                                """.formatted(email, PASSWORD)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("access_token").asText();
    }

    private CashWallet walletOf(String email) {
        Long userId = userRepository.findByEmail(email).orElseThrow().getId();
        return cashWalletRepository.findByUserId(userId).orElseThrow();
    }

    private JsonNode history(String token, String query) throws Exception {
        String body = mockMvc.perform(get("/api/v1/cash/history" + query).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    @Test
    void 잔액을_조회하면_예치금과_묶인_금액과_사용_가능_금액을_받는다() throws Exception {
        String token = signupAndLogin("wallet@test.com");

        mockMvc.perform(get("/api/v1/cash/wallet").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(10_000_000))
                .andExpect(jsonPath("$.tied_balance").value(0))
                .andExpect(jsonPath("$.available_balance").value(10_000_000))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.account_no").value(org.hamcrest.Matchers.matchesPattern("^777\\d{8}1$")));
    }

    @Test
    void 토큰_없이_조회하면_401() throws Exception {
        mockMvc.perform(get("/api/v1/cash/wallet")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/cash/history")).andExpect(status().isUnauthorized());
    }

    @Test
    void 가입_직후_거래내역은_초기_자금_입금_1건이다() throws Exception {
        String token = signupAndLogin("first@test.com");

        JsonNode page = history(token, "");
        assertThat(page.get("items")).hasSize(1);
        JsonNode item = page.get("items").get(0);
        assertThat(item.get("type").asText()).isEqualTo("DEPOSIT");
        assertThat(item.get("amount").asLong()).isEqualTo(10_000_000);
        assertThat(item.get("balance_after").asLong()).isEqualTo(10_000_000);
        assertThat(item.get("created_at").asText()).isNotBlank();
        assertThat(page.get("next_cursor").isNull()).isTrue();
    }

    @Test
    void 거래내역을_커서로_끝까지_넘기면_최신순으로_빠짐없이_한_번씩_나온다() throws Exception {
        String token = signupAndLogin("paging@test.com");
        CashWallet wallet = walletOf("paging@test.com");
        for (int i = 1; i <= 6; i++) { // 가입 입금 1건 + 6건 = 7건
            historyRepository.save(CashWalletHistory.of(wallet.getId(), CashTxType.DEPOSIT, i, 10_000_000L + i, null));
        }

        List<Long> seen = new ArrayList<>();
        String query = "?size=3";
        int pages = 0;
        while (true) {
            JsonNode page = history(token, query);
            page.get("items").forEach(item -> seen.add(item.get("id").asLong()));
            pages++;
            if (page.get("next_cursor").isNull()) break;
            query = "?size=3&cursor=" + page.get("next_cursor").asLong();
        }

        assertThat(pages).isEqualTo(3); // 3건, 3건, 1건
        assertThat(seen).hasSize(7).doesNotHaveDuplicates();
        assertThat(seen).isSortedAccordingTo((a, b) -> Long.compare(b, a)); // id 내림차순 = 최신순
    }

    @Test
    void 마지막_페이지가_size와_딱_맞으면_next_cursor는_null이다() throws Exception {
        String token = signupAndLogin("exact@test.com");
        CashWallet wallet = walletOf("exact@test.com");
        historyRepository.save(CashWalletHistory.of(wallet.getId(), CashTxType.DEPOSIT, 1, 10_000_001L, null));

        JsonNode page = history(token, "?size=2"); // 전체 2건
        assertThat(page.get("items")).hasSize(2);
        assertThat(page.get("next_cursor").isNull()).isTrue();
    }

    @Test
    void 다른_사용자의_거래내역은_보이지_않는다() throws Exception {
        String mine = signupAndLogin("me@test.com");
        signupAndLogin("other@test.com");
        CashWallet other = walletOf("other@test.com");
        historyRepository.save(CashWalletHistory.of(other.getId(), CashTxType.DEPOSIT, 777, 10_000_777L, null));

        JsonNode page = history(mine, "");
        assertThat(page.get("items")).hasSize(1);
        assertThat(page.get("items").get(0).get("amount").asLong()).isEqualTo(10_000_000);
    }

    @Test
    void size가_범위를_벗어나면_1에서_100_사이로_맞춘다() throws Exception {
        String token = signupAndLogin("size@test.com");
        CashWallet wallet = walletOf("size@test.com");
        historyRepository.save(CashWalletHistory.of(wallet.getId(), CashTxType.DEPOSIT, 1, 10_000_001L, null));

        assertThat(history(token, "?size=0").get("items")).hasSize(1);
        assertThat(history(token, "?size=-5").get("items")).hasSize(1);
        assertThat(history(token, "?size=100000").get("items")).hasSize(2);
    }

    @Test
    void cursor가_숫자가_아니면_400() throws Exception {
        String token = signupAndLogin("bad@test.com");

        mockMvc.perform(get("/api/v1/cash/history?cursor=abc").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("400"));
    }
}
