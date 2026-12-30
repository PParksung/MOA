package com.mockinvestment.security.support;

import com.fasterxml.jackson.databind.ObjectMapper;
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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 가입, 로그인, 주문, 체결을 API 로 보내는 공통 도우미. 동시성 테스트들이 같이 쓴다 */
@AutoConfigureMockMvc
public abstract class TradingTestSupport extends IntegrationTest {

    protected static final String API_KEY = "test-internal-api-key-for-moa-security-server";
    protected static final long INITIAL = 10_000_000L;

    @Autowired protected MockMvc mockMvc;
    @Autowired protected ObjectMapper objectMapper;

    /** 가입하고 로그인해 access token 을 돌려준다 */
    protected String signupAndLogin(String email) throws Exception {
        mockMvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "password123", "investment_style": "SHORT_TERM"}
                                """.formatted(email)))
                .andExpect(status().isCreated());
        String login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "password123"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(login).get("access_token").asText();
    }

    protected ResultActions buy(String accessToken, String idempotencyKey, long price, long quantity) throws Exception {
        return mockMvc.perform(post("/api/v1/orders/buy")
                .header("Authorization", "Bearer " + accessToken)
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"stock_code": "005930", "price": %d, "quantity": %d}
                        """.formatted(price, quantity)));
    }

    protected Long buyAndGetId(String accessToken, long price, long quantity) throws Exception {
        String body = buy(accessToken, UUID.randomUUID().toString(), price, quantity)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("order_id").asLong();
    }

    protected ResultActions execute(String executionId, Long orderId, long price, long quantity) throws Exception {
        return mockMvc.perform(post("/internal/v1/executions")
                .header("X-Internal-Api-Key", API_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"execution_id": "%s", "order_id": %d, "price": %d, "quantity": %d}
                        """.formatted(executionId, orderId, price, quantity)));
    }

    /** 작업들을 스레드 풀에 올려 두고 한꺼번에 출발시킨다. 각 작업의 결과를 넣은 순서대로 돌려준다 */
    protected <R> List<R> runAtOnce(List<Callable<R>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(tasks.size(), 32));
        CountDownLatch start = new CountDownLatch(1);
        List<Future<R>> futures = new ArrayList<>();
        for (Callable<R> task : tasks) {
            futures.add(pool.submit(() -> {
                start.await();
                return task.call();
            }));
        }
        start.countDown();
        List<R> results = new ArrayList<>();
        for (Future<R> future : futures) {
            results.add(future.get());
        }
        pool.shutdown();
        return results;
    }
}
