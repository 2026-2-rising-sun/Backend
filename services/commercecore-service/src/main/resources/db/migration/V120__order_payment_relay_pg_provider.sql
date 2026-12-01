-- 결제창이 열려 있는 주문에 Payment가 고른 PG를 함께 저장한다.
ALTER TABLE order_payment_relay
    ADD COLUMN pg_provider VARCHAR(32);

-- V120 이전에는 토스만 사용했으므로 결제창(pg_order_id)이 채워진 기존 행은 TOSS로 채운다.
UPDATE order_payment_relay
SET pg_provider = 'TOSS'
WHERE pg_order_id IS NOT NULL;

ALTER TABLE order_payment_relay
    ADD CONSTRAINT ck_order_payment_relay_pg_provider
        CHECK (pg_provider IS NULL OR pg_provider IN ('TOSS', 'MOCK_2')),
    ADD CONSTRAINT ck_order_payment_relay_checkout_pg_pair
        CHECK ((pg_order_id IS NULL AND pg_provider IS NULL)
            OR (pg_order_id IS NOT NULL AND pg_provider IS NOT NULL));
