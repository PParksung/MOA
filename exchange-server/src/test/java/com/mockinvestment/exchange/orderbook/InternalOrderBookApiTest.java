package com.mockinvestment.exchange.orderbook;

import com.mockinvestment.exchange.support.RedisIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 내부 API: 인증 키, 요청 형식, 주문 넣기 → 시세 → 체결 목록까지 */
@AutoConfigureMockMvc
class InternalOrderBookApiTest extends RedisIntegrationTest {

    @Autowired MockMvc mockMvc;

    private static MockHttpServletRequestBuilder withKey(MockHttpServletRequestBuilder builder) {
        return builder.header("X-Internal-Api-Key", API_KEY).contentType(MediaType.APPLICATION_JSON);
    }

    private static String order(long orderId, long price, long quantity) {
        return """
                {"order_id": %d, "stock_id": 1, "side": "BUY", "price": %d, "quantity": %d}
                """.formatted(orderId, price, quantity);
    }

    @Test
    void 주문을_넣고_시세를_보내면_체결_목록을_받는다() throws Exception {
        mockMvc.perform(withKey(post("/internal/v1/orders")).content(order(1, 70_000, 10)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.added").value(true));

        mockMvc.perform(withKey(post("/internal/v1/quotes")).content("""
                        {"stock_id": 1, "ask_price": 69900, "ask_quantity": 4, "bid_price": 69800, "bid_quantity": 100}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].order_id").value(1))
                .andExpect(jsonPath("$[0].side").value("BUY"))
                .andExpect(jsonPath("$[0].price").value(69_900))
                .andExpect(jsonPath("$[0].quantity").value(4))
                .andExpect(jsonPath("$[0].execution_id").isNotEmpty());

        mockMvc.perform(withKey(get("/internal/v1/orderbook/1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bids[0].price").value(70_000))
                .andExpect(jsonPath("$.bids[0].quantity").value(6));
    }

    @Test
    void 같은_주문을_다시_넣으면_200() throws Exception {
        mockMvc.perform(withKey(post("/internal/v1/orders")).content(order(1, 70_000, 10))).andExpect(status().isCreated());
        mockMvc.perform(withKey(post("/internal/v1/orders")).content(order(1, 70_000, 10)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(false));
    }

    @Test
    void 주문을_취소하면_빠진_수량을_받고_없는_주문은_404() throws Exception {
        mockMvc.perform(withKey(post("/internal/v1/orders")).content(order(1, 70_000, 10))).andExpect(status().isCreated());

        mockMvc.perform(withKey(delete("/internal/v1/orders/1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelled_quantity").value(10));
        mockMvc.perform(withKey(delete("/internal/v1/orders/1"))).andExpect(status().isNotFound());
    }

    @Test
    void 가격이나_수량이_0_이하거나_side가_잘못되면_400() throws Exception {
        mockMvc.perform(withKey(post("/internal/v1/orders")).content(order(1, 0, 10))).andExpect(status().isBadRequest());
        mockMvc.perform(withKey(post("/internal/v1/orders")).content(order(1, 70_000, -1))).andExpect(status().isBadRequest());
        mockMvc.perform(withKey(post("/internal/v1/orders")).content("""
                        {"order_id": 1, "stock_id": 1, "side": "HOLD", "price": 70000, "quantity": 1}
                        """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 내부_API_키가_없거나_틀리면_401() throws Exception {
        mockMvc.perform(post("/internal/v1/orders").contentType(MediaType.APPLICATION_JSON).content(order(1, 70_000, 10)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("401"));
        mockMvc.perform(get("/internal/v1/orderbook/1").header("X-Internal-Api-Key", "wrong-key"))
                .andExpect(status().isUnauthorized());
    }
}
