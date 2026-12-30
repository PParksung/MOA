package com.mockinvestment.security.domain.reconciliation;

import com.mockinvestment.security.support.TradingTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 대사가 실제로 어긋남을 잡아내는지 확인한다. 정상 거래를 만든 뒤 DB 를 직접 고쳐 "잠금이 뚫렸을 때 생길 법한" 상태를 만든다.
 * 그리고 DB CHECK 제약이 말이 안 되는 값을 거부하는지 확인한다.
 */
class ReconciliationIntegrationTest extends TradingTestSupport {

    private Long orderId;

    @BeforeEach
    void setUp() throws Exception {
        String token = signupAndLogin("recon@test.com");
        orderId = buyAndGetId(token, 70_000, 10);                                   // 70만원 묶임
        execute(UUID.randomUUID().toString(), orderId, 69_900, 4).andExpect(status().isCreated()); // 4주 체결
    }

    /** 일부러 어긋나게 만든 데이터를 지워, 공통 대사 검사(모든 테스트 뒤에 실행)가 이 클래스에서 실패하지 않게 한다 */
    @AfterEach
    void removeTamperedData() {
        cleanDatabase();
    }

    /** MySQL 이 CHECK 제약 위반(오류 3819)으로 거부하는지. 메시지에 위반한 제약 이름이 들어 있다 */
    private void assertRejected(String sql, String constraint) {
        assertThatThrownBy(() -> jdbcTemplate.update(sql))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining(constraint);
    }

    private ReconciliationService.Report report() {
        return reconciliationService.check();
    }

    @Test
    void 정상_거래_뒤에는_어긋난_것이_없다() throws Exception {
        assertThat(report().consistent()).isTrue();

        mockMvc.perform(get("/internal/v1/reconciliation").header("X-Internal-Api-Key", API_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consistent").value(true))
                .andExpect(jsonPath("$.mismatches.length()").value(0));
    }

    @Test
    void 대사_API는_내부_API_키가_없으면_401() throws Exception {
        mockMvc.perform(get("/internal/v1/reconciliation")).andExpect(status().isUnauthorized());
    }

    @Test
    void 원장_없이_잔액만_바뀌면_잡아낸다() {
        jdbcTemplate.update("UPDATE cash_wallet SET balance = balance + 1000");

        assertThat(report().consistent()).isFalse();
        assertThat(report().mismatches()).extracting(ReconciliationService.Mismatch::check)
                .containsExactly("cash_balance_vs_ledger");
        ReconciliationService.Mismatch mismatch = report().mismatches().get(0);
        assertThat(mismatch.actual() - mismatch.expected()).isEqualTo(1000);
    }

    @Test
    void 묶인_금액이_열린_주문과_다르면_잡아낸다() {
        jdbcTemplate.update("UPDATE cash_wallet SET tied_balance = tied_balance - 70000"); // 한 주 몫이 두 번 풀린 상황

        assertThat(report().mismatches()).extracting(ReconciliationService.Mismatch::check)
                .containsExactly("tied_balance_vs_open_orders");
    }

    @Test
    void 체결_내역_없이_주문_체결_수량만_늘면_잡아낸다() {
        jdbcTemplate.update("UPDATE orders SET filled_quantity = filled_quantity + 1 WHERE id = ?", orderId);

        // 주문 체결 수량이 체결 내역과 다르고, 그만큼 묶여 있어야 할 금액 계산도 달라진다
        assertThat(report().mismatches()).extracting(ReconciliationService.Mismatch::check)
                .contains("order_filled_vs_matches", "tied_balance_vs_open_orders");
    }

    @Test
    void 같은_체결이_두_번_반영되면_잡아낸다() {
        // 중복 방지(execution_id UNIQUE)가 없었다면 생겼을 상태: 체결 내역만 한 줄 더 있다
        jdbcTemplate.update("""
                INSERT INTO matches (execution_id, order_id, user_id, stock_id, side, price, quantity, created_at)
                SELECT CONCAT(execution_id, '-dup'), order_id, user_id, stock_id, side, price, quantity, created_at FROM matches
                """);

        assertThat(report().mismatches()).extracting(ReconciliationService.Mismatch::check)
                .contains("order_filled_vs_matches", "stock_quantity_vs_matches", "settle_ledger_vs_matches");
    }

    @Test
    void 보유_수량이_체결_내역과_다르면_잡아낸다() {
        jdbcTemplate.update("UPDATE stock_wallet SET quantity = quantity + 1");

        assertThat(report().mismatches()).extracting(ReconciliationService.Mismatch::check)
                .containsExactly("stock_quantity_vs_matches");
    }

    @Test
    void 상태와_체결_수량이_맞지_않으면_잡아낸다() {
        jdbcTemplate.update("UPDATE orders SET status = 'FILLED' WHERE id = ?", orderId); // 4주만 체결됐는데 FILLED

        assertThat(report().mismatches()).extracting(ReconciliationService.Mismatch::check)
                .contains("order_status_vs_filled");
    }

    @Test
    void DB는_음수_잔액과_주문_수량을_넘는_체결을_거부한다() {
        assertRejected("UPDATE cash_wallet SET balance = -1, tied_balance = -1", "chk_cash_wallet_balance");
        assertRejected("UPDATE cash_wallet SET tied_balance = -1", "chk_cash_wallet_tied_non_negative");
        assertRejected("UPDATE cash_wallet SET tied_balance = balance + 1", "chk_cash_wallet_tied");
        assertRejected("UPDATE orders SET filled_quantity = quantity + 1", "chk_orders_filled");
        assertRejected("UPDATE stock_wallet SET quantity = -1", "chk_stock_wallet_quantity");

        assertThat(report().consistent()).isTrue(); // 거부됐으므로 아무것도 바뀌지 않았다
    }
}
