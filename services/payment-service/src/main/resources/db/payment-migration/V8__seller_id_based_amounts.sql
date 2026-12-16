-- 판매자별 금액의 기준을 판매자 주문 번호에서 판매자 ID로 바꾼다. 이전 요청 형식도 받는 동안 판매자 주문 번호는 남긴다.
ALTER TABLE payment_seller_amount ALTER COLUMN seller_order_number DROP NOT NULL;
ALTER TABLE payment_seller_amount ADD CONSTRAINT uq_payment_seller_amount_seller
    UNIQUE (payment_id, seller_id);

-- 교체 중인 이전 버전은 seller_id 없이 저장하므로 NULL을 허용한다.
ALTER TABLE refund_item ADD COLUMN seller_id VARCHAR(36);
ALTER TABLE refund_item ALTER COLUMN seller_order_number DROP NOT NULL;

UPDATE refund_item i
SET seller_id = s.seller_id
FROM refund r, payment_seller_amount s
WHERE i.refund_id = r.id
  AND s.payment_id = r.payment_id
  AND s.seller_order_number = i.seller_order_number;

ALTER TABLE refund_item ADD CONSTRAINT uq_refund_item_seller UNIQUE (refund_id, seller_id);
ALTER TABLE refund_item ADD CONSTRAINT ck_refund_item_seller
    CHECK (seller_id IS NOT NULL OR seller_order_number IS NOT NULL);
