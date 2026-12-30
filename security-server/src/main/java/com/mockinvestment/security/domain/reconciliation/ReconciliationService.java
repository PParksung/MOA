package com.mockinvestment.security.domain.reconciliation;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 대사(reconciliation). 같은 사실을 두 군데에 적어 두고 서로 맞는지 확인한다.
 * 잠금이 제대로 걸렸다면 아래 다섯 가지는 항상 맞아야 한다. 하나라도 어긋나면 어딘가에서 돈이나 수량이 새거나 두 번 반영된 것이다.
 *
 *   1. 계좌 예치금          = 그 계좌 원장의 마지막 거래 후 잔액
 *   2. 계좌의 묶인 금액     = 그 사용자의 열린 매수 주문(PENDING·PARTIAL)의 지정가 x 남은 수량 합계
 *   3. 주문의 체결 수량     = 그 주문의 체결 내역 수량 합계, 그리고 상태가 체결 수량과 맞는다
 *   4. 증권 계좌 보유 수량·총 매입금액 = 그 사용자·종목의 매수 체결 내역 합계
 *   5. 원장의 BUY_SETTLE 합계 = 매수 체결 내역의 체결가 x 수량 합계
 *
 * 한 트랜잭션(REPEATABLE READ, 읽기 전용)에서 실행한다. 첫 조회 시점의 스냅샷을 다섯 쿼리가 같이 보므로,
 * 검사 도중에 주문이나 체결이 들어와도 "계좌는 반영 뒤, 원장은 반영 전" 같은 가짜 불일치가 나오지 않는다.
 * 매도가 생기면 4번은 매도 체결을 빼도록 고쳐야 한다.
 */
@Service
@RequiredArgsConstructor
public class ReconciliationService {

    private final JdbcTemplate jdbc;

    public record Mismatch(String check, String target, long actual, long expected) {
    }

    public record Report(boolean consistent, List<Mismatch> mismatches) {
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report check() {
        List<Mismatch> found = new ArrayList<>();

        collect(found, "cash_balance_vs_ledger", "cash_wallet", """
                SELECT w.id AS id, w.balance AS actual, h.balance_after AS expected
                FROM cash_wallet w
                JOIN cash_wallet_history h
                  ON h.id = (SELECT MAX(id) FROM cash_wallet_history WHERE cash_wallet_id = w.id)
                WHERE w.balance <> h.balance_after
                """);

        collect(found, "tied_balance_vs_open_orders", "cash_wallet", """
                SELECT w.id AS id, w.tied_balance AS actual, COALESCE(o.locked, 0) AS expected
                FROM cash_wallet w
                LEFT JOIN (SELECT user_id, SUM(price * (quantity - filled_quantity)) AS locked
                           FROM orders
                           WHERE side = 'BUY' AND status IN ('PENDING', 'PARTIAL')
                           GROUP BY user_id) o ON o.user_id = w.user_id
                WHERE w.tied_balance <> COALESCE(o.locked, 0)
                """);

        collect(found, "order_filled_vs_matches", "orders", """
                SELECT o.id AS id, o.filled_quantity AS actual, COALESCE(m.filled, 0) AS expected
                FROM orders o
                LEFT JOIN (SELECT order_id, SUM(quantity) AS filled FROM matches GROUP BY order_id) m ON m.order_id = o.id
                WHERE o.filled_quantity <> COALESCE(m.filled, 0)
                """);

        collect(found, "order_status_vs_filled", "orders", """
                SELECT id, filled_quantity AS actual, quantity AS expected
                FROM orders
                WHERE (status = 'PENDING' AND filled_quantity <> 0)
                   OR (status = 'PARTIAL' AND (filled_quantity = 0 OR filled_quantity >= quantity))
                   OR (status = 'FILLED' AND filled_quantity <> quantity)
                   OR (status = 'CANCELLED' AND filled_quantity >= quantity)
                """);

        collect(found, "stock_quantity_vs_matches", "stock_wallet", """
                SELECT s.id AS id, s.quantity AS actual, COALESCE(m.quantity, 0) AS expected
                FROM stock_wallet s
                LEFT JOIN (SELECT user_id, stock_id, SUM(quantity) AS quantity
                           FROM matches WHERE side = 'BUY' GROUP BY user_id, stock_id) m
                       ON m.user_id = s.user_id AND m.stock_id = s.stock_id
                WHERE s.quantity <> COALESCE(m.quantity, 0)
                """);

        collect(found, "stock_buy_amount_vs_matches", "stock_wallet", """
                SELECT s.id AS id, s.total_buy_amount AS actual, COALESCE(m.amount, 0) AS expected
                FROM stock_wallet s
                LEFT JOIN (SELECT user_id, stock_id, SUM(price * quantity) AS amount
                           FROM matches WHERE side = 'BUY' GROUP BY user_id, stock_id) m
                       ON m.user_id = s.user_id AND m.stock_id = s.stock_id
                WHERE s.total_buy_amount <> COALESCE(m.amount, 0)
                """);

        collect(found, "matches_without_stock_wallet", "matches.user_id", """
                SELECT m.user_id AS id, 0 AS actual, SUM(m.quantity) AS expected
                FROM matches m
                LEFT JOIN stock_wallet s ON s.user_id = m.user_id AND s.stock_id = m.stock_id
                WHERE m.side = 'BUY' AND s.id IS NULL
                GROUP BY m.user_id
                """);

        collect(found, "settle_ledger_vs_matches", "cash_wallet", """
                SELECT w.id AS id, COALESCE(h.amount, 0) AS actual, COALESCE(m.amount, 0) AS expected
                FROM cash_wallet w
                LEFT JOIN (SELECT cash_wallet_id, SUM(amount) AS amount
                           FROM cash_wallet_history WHERE type = 'BUY_SETTLE' GROUP BY cash_wallet_id) h
                       ON h.cash_wallet_id = w.id
                LEFT JOIN (SELECT user_id, SUM(price * quantity) AS amount
                           FROM matches WHERE side = 'BUY' GROUP BY user_id) m ON m.user_id = w.user_id
                WHERE COALESCE(h.amount, 0) <> COALESCE(m.amount, 0)
                """);

        return new Report(found.isEmpty(), found);
    }

    private void collect(List<Mismatch> found, String check, String table, String sql) {
        for (Map<String, Object> row : jdbc.queryForList(sql)) {
            found.add(new Mismatch(check, table + "#" + row.get("id"),
                    ((Number) row.get("actual")).longValue(), ((Number) row.get("expected")).longValue()));
        }
    }
}
