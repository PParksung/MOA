-- 애플리케이션의 잠금과 검증이 뚫려도 DB 가 마지막으로 막는다.
-- 잔액이 음수가 되거나 주문 수량보다 많이 체결되는 UPDATE 는 여기서 실패하고, 그 트랜잭션 전체가 취소된다.
ALTER TABLE cash_wallet
    ADD CONSTRAINT chk_cash_wallet_balance CHECK (balance >= 0),
    ADD CONSTRAINT chk_cash_wallet_tied_non_negative CHECK (tied_balance >= 0);

ALTER TABLE orders
    ADD CONSTRAINT chk_orders_price CHECK (price > 0),
    ADD CONSTRAINT chk_orders_quantity CHECK (quantity > 0),
    ADD CONSTRAINT chk_orders_filled CHECK (filled_quantity >= 0 AND filled_quantity <= quantity);

ALTER TABLE matches
    ADD CONSTRAINT chk_matches_price CHECK (price > 0),
    ADD CONSTRAINT chk_matches_quantity CHECK (quantity > 0);
