-- 주문이 exchange-server 대기열에 들어간 것이 확인된 시각.
-- NULL 이면 아직 전달되지 않았거나 전달 결과를 모르는 주문이다. 재전송 대상을 찾는 데 쓴다.
ALTER TABLE orders
    ADD COLUMN exchange_submitted_at DATETIME(6) NULL COMMENT 'exchange-server 대기열 전달 확인 시각. NULL = 미전달';

CREATE INDEX idx_orders_status_submitted ON orders (status, exchange_submitted_at);
