-- ============================================================
-- V3: 주문 접수 (이슈 #15)
--   1) 멱등성 키의 유일 범위를 "전체"에서 "사용자별"로 바꾼다.
--      키는 클라이언트가 만드는 값이라 서로 다른 사용자가 같은 키를 보낼 수 있다.
--      전체 UNIQUE 면 남의 키와 겹쳤다는 이유로 주문이 거부된다.
--   2) 주문 대상 종목 5개를 넣는다. 종목 마스터 연동(market-server) 전까지 쓰는 기준 데이터.
-- ============================================================

ALTER TABLE orders
    DROP INDEX uk_orders_idempotency_key,
    ADD CONSTRAINT uk_orders_user_idempotency_key UNIQUE (user_id, idempotency_key);

INSERT INTO stock (code, name, market, created_at)
VALUES ('005930', '삼성전자', 'KOSPI', NOW(6)),
       ('000660', 'SK하이닉스', 'KOSPI', NOW(6)),
       ('035420', 'NAVER', 'KOSPI', NOW(6)),
       ('035720', '카카오', 'KOSPI', NOW(6)),
       ('247540', '에코프로비엠', 'KOSDAQ', NOW(6));
