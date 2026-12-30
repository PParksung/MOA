package com.mockinvestment.security.domain.order;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockinvestment.security.domain.cashwallet.entity.CashTxType;
import com.mockinvestment.security.domain.cashwallet.entity.CashWallet;
import com.mockinvestment.security.domain.cashwallet.entity.CashWalletHistory;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletHistoryRepository;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletRepository;
import com.mockinvestment.security.domain.order.entity.Order;
import com.mockinvestment.security.domain.order.entity.OrderSide;
import com.mockinvestment.security.domain.order.entity.OrderStatus;
import com.mockinvestment.security.domain.order.repository.OrderRepository;
import com.mockinvestment.security.domain.user.repository.UserRepository;
import com.mockinvestment.security.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 매수 주문 접수 통합 테스트. 가입하면 1,000만원이 들어 있으므로 그 안에서 주문 금액을 묶는다.
 * 종목은 V3 마이그레이션이 넣은 삼성전자(005930)를 쓴다.
 */
@AutoConfigureMockMvc
class BuyOrderIntegrationTest extends IntegrationTest {

    private static final String PASSWORD = "password123";
    private static final String SAMSUNG = "005930";
    private static final long INITIAL = 10_000_000L;

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired UserRepository userRepository;
    @Autowired CashWalletRepository cashWalletRepository;
    @Autowired CashWalletHistoryRepository historyRepository;
    @Autowired OrderRepository orderRepository;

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

    private Long userIdOf(String email) {
        return userRepository.findByEmail(email).orElseThrow().getId();
    }

    private CashWallet walletOf(String email) {
        return cashWalletRepository.findByUserId(userIdOf(email)).orElseThrow();
    }

    private ResultActions buy(String token, String key, String stockCode, long price, long quantity) throws Exception {
        var request = post("/api/v1/orders/buy")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"stock_code": "%s", "price": %d, "quantity": %d}
                        """.formatted(stockCode, price, quantity));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mockMvc.perform(request);
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    @Test
    void 매수_주문을_접수하면_주문_금액이_묶이고_원장에_BUY_LOCK이_남는다() throws Exception {
        String token = signupAndLogin("buy@test.com");

        MvcResult result = buy(token, newKey(), SAMSUNG, 70_000, 10)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.stock_code").value(SAMSUNG))
                .andExpect(jsonPath("$.side").value("BUY"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.filled_quantity").value(0))
                .andReturn();
        long orderId = objectMapper.readTree(result.getResponse().getContentAsString()).get("order_id").asLong();

        // 계좌: 예치금은 그대로, 70만원이 묶임
        CashWallet wallet = walletOf("buy@test.com");
        assertThat(wallet.getBalance()).isEqualTo(INITIAL);
        assertThat(wallet.getTiedBalance()).isEqualTo(700_000);
        assertThat(wallet.getAvailableBalance()).isEqualTo(INITIAL - 700_000);

        // 주문
        Order order = orderRepository.findById(orderId).orElseThrow();
        assertThat(order.getSide()).isEqualTo(OrderSide.BUY);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getPrice()).isEqualTo(70_000);
        assertThat(order.getQuantity()).isEqualTo(10);

        // 원장: 가입 입금 + BUY_LOCK, 주문 id 로 연결
        List<CashWalletHistory> history = historyRepository.findByCashWalletIdOrderByCreatedAtAsc(wallet.getId());
        assertThat(history).hasSize(2);
        CashWalletHistory lock = history.get(1);
        assertThat(lock.getType()).isEqualTo(CashTxType.BUY_LOCK);
        assertThat(lock.getAmount()).isEqualTo(700_000);
        assertThat(lock.getBalanceAfter()).isEqualTo(INITIAL);
        assertThat(lock.getRelatedOrderId()).isEqualTo(orderId);
    }

    @Test
    void 사용_가능_금액보다_큰_주문은_409이고_아무것도_바뀌지_않는다() throws Exception {
        String token = signupAndLogin("poor@test.com");

        buy(token, newKey(), SAMSUNG, 70_000, 143) // 1,001만원
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("insufficient balance"));

        assertThat(walletOf("poor@test.com").getTiedBalance()).isZero();
        assertThat(orderRepository.count()).isZero();
    }

    @Test
    void 사용_가능_금액과_딱_맞는_주문은_접수된다() throws Exception {
        String token = signupAndLogin("exact@test.com");

        buy(token, newKey(), SAMSUNG, 100_000, 100).andExpect(status().isCreated()); // 정확히 1,000만원

        assertThat(walletOf("exact@test.com").getAvailableBalance()).isZero();
        buy(token, newKey(), SAMSUNG, 1, 1).andExpect(status().isConflict()); // 1원도 더 못 묶는다
    }

    @Test
    void 호가_단위에_맞지_않는_가격은_400() throws Exception {
        String token = signupAndLogin("tick@test.com");

        buy(token, newKey(), SAMSUNG, 70_050, 1) // 5만원 이상은 100원 단위
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("price does not match tick size"));
    }

    @Test
    void 가격이나_수량이_0_이하면_400() throws Exception {
        String token = signupAndLogin("zero@test.com");

        buy(token, newKey(), SAMSUNG, 0, 1).andExpect(status().isBadRequest());
        buy(token, newKey(), SAMSUNG, 70_000, 0).andExpect(status().isBadRequest());
        buy(token, newKey(), SAMSUNG, 70_000, -1).andExpect(status().isBadRequest());
    }

    @Test
    void 가격_곱하기_수량이_long_범위를_넘으면_400() throws Exception {
        String token = signupAndLogin("overflow@test.com");

        buy(token, newKey(), SAMSUNG, 9_000_000_000_000_000L, 2_000) // 곱하면 음수로 뒤집히는 값
                .andExpect(status().isBadRequest());
        assertThat(walletOf("overflow@test.com").getTiedBalance()).isZero();
    }

    @Test
    void 없는_종목은_404() throws Exception {
        String token = signupAndLogin("nostock@test.com");

        buy(token, newKey(), "999999", 70_000, 1)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("stock not found"));
    }

    @Test
    void 멱등성_키_헤더가_없으면_400() throws Exception {
        String token = signupAndLogin("nokey@test.com");

        buy(token, null, SAMSUNG, 70_000, 1)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Idempotency-Key: required"));
    }

    @Test
    void 토큰이_없으면_401() throws Exception {
        mockMvc.perform(post("/api/v1/orders/buy")
                        .header("Idempotency-Key", newKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"stock_code": "005930", "price": 70000, "quantity": 1}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 같은_멱등성_키로_다시_보내면_200으로_같은_주문을_받고_금액은_한_번만_묶인다() throws Exception {
        String token = signupAndLogin("retry@test.com");
        String key = newKey();

        String first = buy(token, key, SAMSUNG, 70_000, 10).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String second = buy(token, key, SAMSUNG, 70_000, 10).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(objectMapper.readTree(second).get("order_id").asLong())
                .isEqualTo(objectMapper.readTree(first).get("order_id").asLong());
        assertThat(orderRepository.count()).isEqualTo(1);
        assertThat(walletOf("retry@test.com").getTiedBalance()).isEqualTo(700_000);
    }

    @Test
    void 같은_멱등성_키에_다른_내용을_보내면_409() throws Exception {
        String token = signupAndLogin("reuse@test.com");
        String key = newKey();
        buy(token, key, SAMSUNG, 70_000, 10).andExpect(status().isCreated());

        buy(token, key, SAMSUNG, 70_000, 20)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("idempotency key reused with a different request"));

        assertThat(walletOf("reuse@test.com").getTiedBalance()).isEqualTo(700_000);
    }

    @Test
    void 다른_사용자가_같은_멱등성_키를_써도_각자_주문이_접수된다() throws Exception {
        String a = signupAndLogin("a@test.com");
        String b = signupAndLogin("b@test.com");
        String key = newKey();

        buy(a, key, SAMSUNG, 70_000, 1).andExpect(status().isCreated());
        buy(b, key, SAMSUNG, 70_000, 1).andExpect(status().isCreated());

        assertThat(orderRepository.findByUserId(userIdOf("a@test.com"))).hasSize(1);
        assertThat(orderRepository.findByUserId(userIdOf("b@test.com"))).hasSize(1);
    }

    @Test
    void 동시에_100건을_주문해도_잔액만큼만_접수되고_묶인_금액이_예치금을_넘지_않는다() throws Exception {
        String token = signupAndLogin("race@test.com");
        int requests = 100;                 // 100만원짜리 주문 100건. 1,000만원으로는 10건만 가능
        ExecutorService pool = Executors.newFixedThreadPool(32);
        CountDownLatch start = new CountDownLatch(1);

        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < requests; i++) {
            Callable<Integer> call = () -> {
                start.await();
                return buy(token, newKey(), SAMSUNG, 100_000, 10).andReturn().getResponse().getStatus();
            };
            results.add(pool.submit(call));
        }
        start.countDown();

        int created = 0;
        int conflict = 0;
        for (Future<Integer> result : results) {
            int status = result.get();
            if (status == 201) created++;
            else if (status == 409) conflict++;
        }
        pool.shutdown();

        assertThat(created).isEqualTo(10);
        assertThat(conflict).isEqualTo(90);

        CashWallet wallet = walletOf("race@test.com");
        assertThat(wallet.getBalance()).isEqualTo(INITIAL);
        assertThat(wallet.getTiedBalance()).isEqualTo(INITIAL);
        assertThat(orderRepository.findByUserId(userIdOf("race@test.com"))).hasSize(10);

        // 원장의 BUY_LOCK 합계 = 묶인 금액 (대사)
        long lockedInLedger = historyRepository.findByCashWalletIdOrderByCreatedAtAsc(wallet.getId()).stream()
                .filter(h -> h.getType() == CashTxType.BUY_LOCK)
                .mapToLong(CashWalletHistory::getAmount)
                .sum();
        assertThat(lockedInLedger).isEqualTo(wallet.getTiedBalance());
    }

    @Test
    void 같은_멱등성_키로_동시에_20건을_보내도_주문은_1건이다() throws Exception {
        String token = signupAndLogin("samekey@test.com");
        String key = newKey();
        int requests = 20;
        ExecutorService pool = Executors.newFixedThreadPool(requests);
        CountDownLatch start = new CountDownLatch(1);

        List<Future<MvcResult>> results = new ArrayList<>();
        for (int i = 0; i < requests; i++) {
            Callable<MvcResult> call = () -> {
                start.await();
                return buy(token, key, SAMSUNG, 70_000, 10).andReturn();
            };
            results.add(pool.submit(call));
        }
        start.countDown();

        int created = 0;
        int replayed = 0;
        Set<Long> orderIds = new HashSet<>();
        for (Future<MvcResult> result : results) {
            MvcResult mvc = result.get();
            int status = mvc.getResponse().getStatus();
            if (status == 201) created++;
            else if (status == 200) replayed++;
            JsonNode body = objectMapper.readTree(mvc.getResponse().getContentAsString());
            if (body.has("order_id")) orderIds.add(body.get("order_id").asLong());
        }
        pool.shutdown();

        assertThat(created).isEqualTo(1);
        assertThat(replayed).isEqualTo(requests - 1);
        assertThat(orderIds).hasSize(1);
        assertThat(orderRepository.count()).isEqualTo(1);
        assertThat(walletOf("samekey@test.com").getTiedBalance()).isEqualTo(700_000);
    }
}
