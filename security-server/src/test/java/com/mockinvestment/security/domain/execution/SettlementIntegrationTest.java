package com.mockinvestment.security.domain.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockinvestment.security.domain.cashwallet.entity.CashTxType;
import com.mockinvestment.security.domain.cashwallet.entity.CashWallet;
import com.mockinvestment.security.domain.cashwallet.entity.CashWalletHistory;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletHistoryRepository;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletRepository;
import com.mockinvestment.security.domain.execution.entity.Match;
import com.mockinvestment.security.domain.execution.repository.MatchRepository;
import com.mockinvestment.security.domain.order.entity.Order;
import com.mockinvestment.security.domain.order.entity.OrderStatus;
import com.mockinvestment.security.domain.order.repository.OrderRepository;
import com.mockinvestment.security.domain.stockwallet.entity.StockTxType;
import com.mockinvestment.security.domain.stockwallet.entity.StockWallet;
import com.mockinvestment.security.domain.stockwallet.entity.StockWalletHistory;
import com.mockinvestment.security.domain.stockwallet.repository.StockWalletHistoryRepository;
import com.mockinvestment.security.domain.stockwallet.repository.StockWalletRepository;
import com.mockinvestment.security.domain.user.repository.UserRepository;
import com.mockinvestment.security.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.ArrayList;
import java.util.List;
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
 * 매수 체결 반영 통합 테스트. 가입(1,000만원) → 삼성전자 70,000원 x 10주 매수 주문(70만원 묶임)을 만들어 두고
 * 내부 API 로 체결을 보낸다.
 */
@AutoConfigureMockMvc
class SettlementIntegrationTest extends IntegrationTest {

    private static final String EMAIL = "settle@test.com";
    private static final String PASSWORD = "password123";
    private static final String API_KEY = "test-internal-api-key-for-moa-security-server";
    private static final long INITIAL = 10_000_000L;

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired UserRepository userRepository;
    @Autowired CashWalletRepository cashWalletRepository;
    @Autowired CashWalletHistoryRepository cashHistoryRepository;
    @Autowired StockWalletRepository stockWalletRepository;
    @Autowired StockWalletHistoryRepository stockHistoryRepository;
    @Autowired OrderRepository orderRepository;
    @Autowired MatchRepository matchRepository;

    private String accessToken;
    private Long userId;
    private Long orderId;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "%s", "investment_style": "SHORT_TERM"}
                                """.formatted(EMAIL, PASSWORD)))
                .andExpect(status().isCreated());
        String login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "%s"}
                                """.formatted(EMAIL, PASSWORD)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        accessToken = objectMapper.readTree(login).get("access_token").asText();
        userId = userRepository.findByEmail(EMAIL).orElseThrow().getId();
        orderId = placeBuyOrder(70_000, 10);
    }

    private Long placeBuyOrder(long price, long quantity) throws Exception {
        String body = mockMvc.perform(post("/api/v1/orders/buy")
                        .header("Authorization", "Bearer " + accessToken)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"stock_code": "005930", "price": %d, "quantity": %d}
                                """.formatted(price, quantity)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("order_id").asLong();
    }

    private ResultActions execute(String executionId, Long orderId, long price, long quantity) throws Exception {
        return mockMvc.perform(post("/internal/v1/executions")
                .header("X-Internal-Api-Key", API_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"execution_id": "%s", "order_id": %d, "price": %d, "quantity": %d}
                        """.formatted(executionId, orderId, price, quantity)));
    }

    private static String newId() {
        return UUID.randomUUID().toString();
    }

    private CashWallet cashWallet() {
        return cashWalletRepository.findByUserId(userId).orElseThrow();
    }

    private Order order() {
        return orderRepository.findById(orderId).orElseThrow();
    }

    private StockWallet stockWallet() {
        return stockWalletRepository.findByUserIdAndStockId(userId, order().getStockId()).orElseThrow();
    }

    @Test
    void 전량_체결되면_주문은_FILLED이고_돈이_빠지고_주식이_들어온다() throws Exception {
        execute(newId(), orderId, 70_000, 10)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.order_status").value("FILLED"))
                .andExpect(jsonPath("$.filled_quantity").value(10));

        assertThat(order().getStatus()).isEqualTo(OrderStatus.FILLED);

        // 현금: 70만원이 묶인 금액에서 빠지고 예치금에서도 빠진다
        CashWallet cash = cashWallet();
        assertThat(cash.getBalance()).isEqualTo(INITIAL - 700_000);
        assertThat(cash.getTiedBalance()).isZero();
        List<CashWalletHistory> cashHistory = cashHistoryRepository.findByCashWalletIdOrderByCreatedAtAsc(cash.getId());
        CashWalletHistory settle = cashHistory.get(cashHistory.size() - 1);
        assertThat(settle.getType()).isEqualTo(CashTxType.BUY_SETTLE);
        assertThat(settle.getAmount()).isEqualTo(700_000);
        assertThat(settle.getBalanceAfter()).isEqualTo(INITIAL - 700_000);
        assertThat(settle.getRelatedOrderId()).isEqualTo(orderId);

        // 증권 계좌: 첫 체결에서 만들어지고 10주, 총 매입금액 70만원
        StockWallet stock = stockWallet();
        assertThat(stock.getQuantity()).isEqualTo(10);
        assertThat(stock.getTotalBuyAmount()).isEqualTo(700_000);
        List<StockWalletHistory> stockHistory = stockHistoryRepository.findByStockWalletIdOrderByIdAsc(stock.getId());
        assertThat(stockHistory).hasSize(1);
        assertThat(stockHistory.get(0).getType()).isEqualTo(StockTxType.BUY_IN);
        assertThat(stockHistory.get(0).getQuantityAfter()).isEqualTo(10);

        // 체결 내역
        List<Match> matches = matchRepository.findByOrderIdOrderByIdAsc(orderId);
        assertThat(matches).hasSize(1);
        assertThat(matches.get(0).getPrice()).isEqualTo(70_000);
        assertThat(matches.get(0).getQuantity()).isEqualTo(10);
        assertThat(matches.get(0).getUserId()).isEqualTo(userId);
    }

    @Test
    void 나눠서_체결되면_PARTIAL을_거쳐_FILLED가_된다() throws Exception {
        execute(newId(), orderId, 70_000, 4)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.order_status").value("PARTIAL"))
                .andExpect(jsonPath("$.filled_quantity").value(4));

        assertThat(cashWallet().getBalance()).isEqualTo(INITIAL - 280_000);
        assertThat(cashWallet().getTiedBalance()).isEqualTo(420_000); // 남은 6주 몫은 계속 묶여 있다

        execute(newId(), orderId, 70_000, 6)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.order_status").value("FILLED"));

        assertThat(cashWallet().getTiedBalance()).isZero();
        assertThat(stockWallet().getQuantity()).isEqualTo(10);
        assertThat(matchRepository.findByOrderIdOrderByIdAsc(orderId)).hasSize(2);
    }

    @Test
    void 지정가보다_싸게_체결되면_차액은_사용_가능_금액으로_돌아온다() throws Exception {
        execute(newId(), orderId, 69_500, 10).andExpect(status().isCreated()); // 지정가 70,000

        CashWallet cash = cashWallet();
        assertThat(cash.getBalance()).isEqualTo(INITIAL - 695_000); // 실제로 나간 돈은 체결가 기준
        assertThat(cash.getTiedBalance()).isZero();                  // 묶을 때 기준(지정가)으로 전부 풀린다
        assertThat(cash.getAvailableBalance()).isEqualTo(INITIAL - 695_000);
        assertThat(stockWallet().getTotalBuyAmount()).isEqualTo(695_000);
    }

    @Test
    void 지정가보다_비싼_체결은_409이고_아무것도_바뀌지_않는다() throws Exception {
        execute(newId(), orderId, 70_100, 10)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("execution price is above the limit price"));

        assertThat(order().getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(cashWallet().getBalance()).isEqualTo(INITIAL);
        assertThat(cashWallet().getTiedBalance()).isEqualTo(700_000);
        assertThat(matchRepository.count()).isZero();
    }

    @Test
    void 남은_수량보다_많은_체결은_409() throws Exception {
        execute(newId(), orderId, 70_000, 7).andExpect(status().isCreated());

        execute(newId(), orderId, 70_000, 4) // 남은 건 3주
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("execution quantity exceeds remaining quantity"));

        assertThat(order().getFilledQuantity()).isEqualTo(7);
    }

    @Test
    void 이미_전량_체결된_주문에_온_체결은_409() throws Exception {
        execute(newId(), orderId, 70_000, 10).andExpect(status().isCreated());

        execute(newId(), orderId, 70_000, 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("order is not open"));
    }

    @Test
    void 없는_주문은_404() throws Exception {
        execute(newId(), 999_999L, 70_000, 1).andExpect(status().isNotFound());
    }

    @Test
    void 같은_체결이_다시_오면_200이고_한_번만_반영된다() throws Exception {
        String executionId = newId();
        execute(executionId, orderId, 70_000, 4).andExpect(status().isCreated());

        execute(executionId, orderId, 70_000, 4)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filled_quantity").value(4));

        assertThat(order().getFilledQuantity()).isEqualTo(4);
        assertThat(cashWallet().getBalance()).isEqualTo(INITIAL - 280_000);
        assertThat(matchRepository.count()).isEqualTo(1);
    }

    @Test
    void 같은_체결_id를_다른_주문에_쓰면_409() throws Exception {
        String executionId = newId();
        Long other = placeBuyOrder(70_000, 1);
        execute(executionId, orderId, 70_000, 1).andExpect(status().isCreated());

        execute(executionId, other, 70_000, 1).andExpect(status().isConflict());
    }

    @Test
    void 내부_API_키가_없거나_틀리면_401() throws Exception {
        String body = """
                {"execution_id": "x", "order_id": %d, "price": 70000, "quantity": 1}
                """.formatted(orderId);

        mockMvc.perform(post("/internal/v1/executions").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/internal/v1/executions").header("X-Internal-Api-Key", "wrong-key")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        assertThat(matchRepository.count()).isZero();
    }

    @Test
    void 사용자_토큰으로는_내부_API를_호출할_수_없다_403() throws Exception {
        mockMvc.perform(post("/internal/v1/executions")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"execution_id": "x", "order_id": %d, "price": 70000, "quantity": 10}
                                """.formatted(orderId)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("403"));
        assertThat(matchRepository.count()).isZero();
    }

    @Test
    void 내부_API_키로는_사용자_API를_호출할_수_없다() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/users/me")
                        .header("X-Internal-Api-Key", API_KEY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 한_주문에_1주씩_20건이_동시에_체결돼도_주문_수량만큼만_반영된다() throws Exception {
        int requests = 20; // 주문은 10주
        List<Integer> statuses = runConcurrently(requests, i -> execute(newId(), orderId, 70_000, 1));

        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(10);
        assertThat(statuses.stream().filter(s -> s == 409).count()).isEqualTo(10);

        assertThat(order().getStatus()).isEqualTo(OrderStatus.FILLED);
        assertThat(order().getFilledQuantity()).isEqualTo(10);
        assertThat(cashWallet().getBalance()).isEqualTo(INITIAL - 700_000);
        assertThat(cashWallet().getTiedBalance()).isZero();
        assertThat(stockWallet().getQuantity()).isEqualTo(10);
        assertThat(matchRepository.findByOrderIdOrderByIdAsc(orderId)).hasSize(10);
        assertLedgerMatchesBalance();
    }

    @Test
    void 같은_체결이_동시에_10번_와도_한_번만_반영된다() throws Exception {
        String executionId = newId();
        List<Integer> statuses = runConcurrently(10, i -> execute(executionId, orderId, 70_000, 4));

        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(1);
        assertThat(statuses.stream().filter(s -> s == 200).count()).isEqualTo(9);
        assertThat(order().getFilledQuantity()).isEqualTo(4);
        assertThat(matchRepository.count()).isEqualTo(1);
        assertLedgerMatchesBalance();
    }

    @Test
    void 체결과_새_주문_접수가_동시에_일어나도_잔액이_맞는다() throws Exception {
        // 체결 10건(1주씩)과 10만원짜리 새 주문 20건을 섞어서 동시에 보낸다
        List<Integer> statuses = runConcurrently(30, i -> i % 3 == 0
                ? execute(newId(), orderId, 70_000, 1)
                : mockMvc.perform(post("/api/v1/orders/buy")
                        .header("Authorization", "Bearer " + accessToken)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"stock_code": "005930", "price": 100000, "quantity": 1}
                                """)));

        assertThat(statuses).allMatch(s -> s == 201);

        CashWallet cash = cashWallet();
        assertThat(order().getFilledQuantity()).isEqualTo(10);
        assertThat(cash.getBalance()).isEqualTo(INITIAL - 700_000);
        assertThat(cash.getTiedBalance()).isEqualTo(20 * 100_000L); // 새 주문 20건만 묶여 있다
        assertLedgerMatchesBalance();
    }

    /** 대사: 원장의 마지막 balance_after = 현재 예치금, 입금 - BUY_SETTLE 합계 = 현재 예치금 */
    private void assertLedgerMatchesBalance() {
        CashWallet cash = cashWallet();
        List<CashWalletHistory> history = cashHistoryRepository.findByCashWalletIdOrderByCreatedAtAsc(cash.getId());
        long deposits = history.stream().filter(h -> h.getType() == CashTxType.DEPOSIT).mapToLong(CashWalletHistory::getAmount).sum();
        long settled = history.stream().filter(h -> h.getType() == CashTxType.BUY_SETTLE).mapToLong(CashWalletHistory::getAmount).sum();
        assertThat(deposits - settled).isEqualTo(cash.getBalance());
        long minBalanceAfter = history.stream().mapToLong(CashWalletHistory::getBalanceAfter).min().orElseThrow();
        assertThat(minBalanceAfter).isEqualTo(cash.getBalance());
    }

    private interface Request {
        ResultActions send(int index) throws Exception;
    }

    private List<Integer> runConcurrently(int requests, Request request) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(requests);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < requests; i++) {
            int index = i;
            Callable<Integer> call = () -> {
                start.await();
                return request.send(index).andReturn().getResponse().getStatus();
            };
            futures.add(pool.submit(call));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : futures) {
            statuses.add(future.get());
        }
        pool.shutdown();
        return statuses;
    }
}
