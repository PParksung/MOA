-- ============================================================
-- V4: 매수 체결 결과 반영
--   1) matches 를 시세 기준 체결 구조로 바꾼다.
--      V1 은 유저끼리 체결되는 구조(매수 주문 + 매도 주문)였다. 지금은 실제 호가 잔량을 상대로 체결하므로
--      체결 1건에 유저 주문은 하나뿐이다. 아직 데이터가 없는 테이블이라 지우고 다시 만든다.
--      execution_id: exchange-server 가 체결마다 붙이는 값. 같은 체결이 두 번 전달돼도 UNIQUE 로 한 번만 반영된다.
--   2) stock_wallet 에 CHECK 제약 추가 (cash_wallet 의 chk_cash_wallet_tied 와 같은 목적).
-- ============================================================

DROP TABLE matches;

CREATE TABLE matches (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    execution_id VARCHAR(64) NOT NULL COMMENT 'exchange-server 가 붙이는 체결 식별자 (중복 반영 방지)',
    order_id     BIGINT      NOT NULL,
    user_id      BIGINT      NOT NULL COMMENT '조회용 비정규화 (orders JOIN 제거)',
    stock_id     BIGINT      NOT NULL,
    side         VARCHAR(4)  NOT NULL COMMENT 'BUY / SELL',
    price        BIGINT      NOT NULL COMMENT '체결가',
    quantity     BIGINT      NOT NULL COMMENT '체결 수량',
    created_at   DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_matches_execution UNIQUE (execution_id),
    CONSTRAINT fk_matches_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT fk_matches_stock FOREIGN KEY (stock_id) REFERENCES stock (id),
    INDEX idx_matches_user_created (user_id, created_at),
    INDEX idx_matches_stock_created (stock_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

ALTER TABLE stock_wallet
    ADD CONSTRAINT chk_stock_wallet_quantity CHECK (quantity >= 0),
    ADD CONSTRAINT chk_stock_wallet_tied CHECK (tied_quantity >= 0 AND tied_quantity <= quantity);
