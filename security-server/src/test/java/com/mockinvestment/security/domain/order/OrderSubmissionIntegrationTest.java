package com.mockinvestment.security.domain.order;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockinvestment.security.domain.cashwallet.entity.CashTxType;
import com.mockinvestment.security.domain.cashwallet.entity.CashWallet;
import com.mockinvestment.security.domain.cashwallet.entity.CashWalletHistory;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletHistoryRepository;
import com.mockinvestment.security.domain.cashwallet.repository.CashWalletRepository;
import com.mockinvestment.security.domain.order.client.ExchangeRejectedException;
import com.mockinvestment.security.domain.order.client.ExchangeUnavailableException;
import com.mockinvestment.security.domain.order.entity.Order;
import com.mockinvestment.security.domain.order.entity.OrderSide;
import com.mockinvestment.security.domain.order.entity.OrderStatus;
import com.mockinvestment.security.domain.order.repository.OrderRepository;
import com.mockinvestment.security.domain.order.service.OrderSubmissionService;
import com.mockinvestment.security.domain.user.repository.UserRepository;
import com.mockinvestment.security.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 접수된 주문을 exchange-server 대기열에 전달하는 흐름. exchange-server 는 가짜(exchangeClient)로 바꿔
 * 성공, 거부, 응답 없음을 만들어 낸다. 주기 작업은 꺼 두고 resubmitPending() 을 직접 부른다.
 */
@AutoConfigureMockMvc
class OrderSubmissionIntegrationTest extends IntegrationTest {

    private static final String EMAIL = "submit@test.com";
    private static final String PASSWORD = "password123";
    private static final String API_KEY = "test-internal-api-key-for-moa-security-server";
    private static final long INITIAL = 10_000_000L;

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired UserRepository userRepository;
    @Autowired CashWalletRepository cashWalletRepository;
    @Autowired CashWalletHistoryRepository cashHistoryRepository;
    @Autowired OrderRepository orderRepository;
    @Autowired OrderSubmissionService submissionService;

    private String accessToken;
    private Long userId;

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
    }

    /** 삼성전자 70,000원 x 10주 (70만원) */
    private ResultActions buy(String idempotencyKey) throws Exception {
        return mockMvc.perform(post("/api/v1/orders/buy")
                .header("Authorization", "Bearer " + accessToken)
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"stock_code": "005930", "price": 70000, "quantity": 10}
                        """));
    }

    private Long buyAndGetId() throws Exception {
        String body = buy(UUID.randomUUID().toString()).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("order_id").asLong();
    }

    private void exchangeDown() {
        doThrow(new ExchangeUnavailableException("down", null)).when(exchangeClient)
                .addOrder(anyLong(), anyLong(), any(), anyLong(), anyLong());
        doThrow(new ExchangeUnavailableException("down", null)).when(exchangeClient).cancelOrder(anyLong());
    }

    /** 주문이 접수된 지 seconds 초 지난 것처럼 만든다 */
    private void age(Long orderId, int seconds) {
        jdbcTemplate.update("UPDATE orders SET created_at = created_at - INTERVAL ? SECOND WHERE id = ?", seconds, orderId);
    }

    private Order order(Long orderId) {
        return orderRepository.findById(orderId).orElseThrow();
    }

    private CashWallet wallet() {
        return cashWalletRepository.findByUserId(userId).orElseThrow();
    }

    private List<CashWalletHistory> history() {
        return cashHistoryRepository.findByCashWalletIdOrderByCreatedAtAsc(wallet().getId());
    }

    @Test
    void 주문이_접수되면_대기열에_전달하고_전달_시각을_남긴다() throws Exception {
        Long orderId = buyAndGetId();

        verify(exchangeClient).addOrder(orderId, order(orderId).getStockId(), OrderSide.BUY, 70_000L, 10L);
        assertThat(order(orderId).isSubmitted()).isTrue();
        assertThat(order(orderId).getStatus()).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void 같은_키로_다시_온_요청은_대기열에_다시_보내지_않는다() throws Exception {
        String key = UUID.randomUUID().toString();
        buy(key).andExpect(status().isCreated());
        buy(key).andExpect(status().isOk());

        verify(exchangeClient, times(1)).addOrder(anyLong(), anyLong(), any(), anyLong(), anyLong());
    }

    @Test
    void 대기열이_응답하지_않아도_접수는_성공이고_금액은_묶인_채로_남는다() throws Exception {
        exchangeDown();

        String body = buy(UUID.randomUUID().toString())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        Long orderId = objectMapper.readTree(body).get("order_id").asLong();

        assertThat(order(orderId).isSubmitted()).isFalse();
        assertThat(wallet().getTiedBalance()).isEqualTo(700_000);
    }

    @Test
    void 전달하지_못한_주문은_주기_작업이_다시_보낸다() throws Exception {
        exchangeDown();
        Long orderId = buyAndGetId();
        age(orderId, 10);

        submissionService.resubmitPending(); // 아직 응답 없음
        assertThat(order(orderId).isSubmitted()).isFalse();

        reset(exchangeClient);               // 복구
        submissionService.resubmitPending();

        verify(exchangeClient).addOrder(orderId, order(orderId).getStockId(), OrderSide.BUY, 70_000L, 10L);
        assertThat(order(orderId).isSubmitted()).isTrue();
        assertThat(order(orderId).getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(wallet().getTiedBalance()).isEqualTo(700_000);
    }

    @Test
    void 방금_접수된_주문과_이미_전달된_주문은_다시_보내지_않는다() throws Exception {
        buyAndGetId();           // 전달됨
        exchangeDown();
        buyAndGetId();           // 미전달이지만 방금 접수됨
        reset(exchangeClient);

        submissionService.resubmitPending();

        verify(exchangeClient, never()).addOrder(anyLong(), anyLong(), any(), anyLong(), anyLong());
    }

    @Test
    void 대기열이_거부하면_주문을_취소하고_묶은_금액을_되돌린다() throws Exception {
        doThrow(new ExchangeRejectedException("400")).when(exchangeClient)
                .addOrder(anyLong(), anyLong(), any(), anyLong(), anyLong());

        String body = buy(UUID.randomUUID().toString())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andReturn().getResponse().getContentAsString();
        Long orderId = objectMapper.readTree(body).get("order_id").asLong();

        assertThat(order(orderId).getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(wallet().getBalance()).isEqualTo(INITIAL);
        assertThat(wallet().getTiedBalance()).isZero();
        assertThat(history()).extracting(CashWalletHistory::getType)
                .containsExactly(CashTxType.DEPOSIT, CashTxType.BUY_LOCK, CashTxType.BUY_UNLOCK);
        CashWalletHistory unlock = history().get(2);
        assertThat(unlock.getAmount()).isEqualTo(700_000);
        assertThat(unlock.getBalanceAfter()).isEqualTo(INITIAL);
        assertThat(unlock.getRelatedOrderId()).isEqualTo(orderId);
    }

    @Test
    void 제한_시간이_지나도록_전달하지_못한_주문은_대기열에서_뺀_뒤_취소한다() throws Exception {
        exchangeDown();
        Long orderId = buyAndGetId();
        age(orderId, 61);
        reset(exchangeClient); // 복구됐지만 제한 시간은 이미 지났다

        submissionService.resubmitPending();

        verify(exchangeClient).cancelOrder(orderId);
        verify(exchangeClient, never()).addOrder(anyLong(), anyLong(), any(), anyLong(), anyLong());
        assertThat(order(orderId).getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(wallet().getTiedBalance()).isZero();
        assertThat(wallet().getBalance()).isEqualTo(INITIAL);
    }

    @Test
    void 제한_시간이_지났어도_대기열에서_뺐다는_응답을_못_받으면_금액을_풀지_않는다() throws Exception {
        exchangeDown();
        Long orderId = buyAndGetId();
        age(orderId, 61);

        submissionService.resubmitPending();

        // 응답이 없었던 전달이 실제로는 들어가 있을 수 있다. 체결될 수 있는 주문의 돈을 풀면 안 된다
        assertThat(order(orderId).getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(wallet().getTiedBalance()).isEqualTo(700_000);
    }

    @Test
    void 전달_응답을_못_받은_주문에_체결이_오면_전달된_것으로_확정한다() throws Exception {
        exchangeDown();
        Long orderId = buyAndGetId();

        execute(orderId, 4).andExpect(status().isCreated());

        assertThat(order(orderId).isSubmitted()).isTrue();
        assertThat(order(orderId).getStatus()).isEqualTo(OrderStatus.PARTIAL);
    }

    @Test
    void 일부_체결된_뒤에_취소되면_남은_수량의_금액만_되돌린다() throws Exception {
        exchangeDown();
        Long orderId = buyAndGetId();
        jdbcTemplate.update("UPDATE orders SET filled_quantity = 4, status = 'PARTIAL' WHERE id = ?", orderId);
        jdbcTemplate.update("UPDATE cash_wallet SET balance = balance - 280000, tied_balance = tied_balance - 280000 WHERE user_id = ?", userId);
        age(orderId, 61);
        reset(exchangeClient);

        submissionService.resubmitPending();

        assertThat(order(orderId).getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order(orderId).getFilledQuantity()).isEqualTo(4);
        assertThat(wallet().getTiedBalance()).isZero();                    // 남은 6주 몫 42만원 해제
        assertThat(wallet().getBalance()).isEqualTo(INITIAL - 280_000);    // 체결된 4주 몫은 그대로
    }

    @Test
    void 취소와_체결이_동시에_와도_돈이_두_번_빠지거나_두_번_풀리지_않는다() throws Exception {
        for (int round = 0; round < 10; round++) {
            exchangeDown();
            Long orderId = buyAndGetId();
            age(orderId, 61);
            reset(exchangeClient);

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch start = new CountDownLatch(1);
            Future<?> cancel = pool.submit(() -> {
                start.await();
                submissionService.resubmitPending();
                return null;
            });
            Future<Integer> fill = pool.submit(() -> {
                start.await();
                return execute(orderId, 10).andReturn().getResponse().getStatus();
            });
            start.countDown();
            cancel.get();
            int fillStatus = fill.get();
            pool.shutdown();

            Order order = order(orderId);
            if (fillStatus == 201) {          // 체결이 먼저 끝났다
                assertThat(order.getStatus()).isEqualTo(OrderStatus.FILLED);
            } else {                          // 취소가 먼저 끝났다. 체결은 409
                assertThat(fillStatus).isEqualTo(409);
                assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            }
            // 어느 쪽이든 이 주문의 묶인 금액은 정확히 한 번만 정리된다
            assertThat(wallet().getTiedBalance()).isZero();
            long settled = history().stream().filter(h -> h.getType() == CashTxType.BUY_SETTLE).mapToLong(CashWalletHistory::getAmount).sum();
            assertThat(wallet().getBalance()).isEqualTo(INITIAL - settled);
        }
    }

    private ResultActions execute(Long orderId, long quantity) throws Exception {
        return mockMvc.perform(post("/internal/v1/executions")
                .header("X-Internal-Api-Key", API_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"execution_id": "%s", "order_id": %d, "price": 70000, "quantity": %d}
                        """.formatted(UUID.randomUUID(), orderId, quantity)));
    }
}
