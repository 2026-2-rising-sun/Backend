ALTER TABLE orders ADD COLUMN paid_at timestamptz;
-- 결제된 주문의 행은 그 뒤에 바뀌지 않았으므로 마지막 변경 시각이 결제 확정 시각이다.
UPDATE orders SET paid_at = updated_at WHERE status = 'PAID';

-- Payment는 확정 결과만 보내므로 결과를 기다리는 상태를 하나로 합친다.
UPDATE refund_request SET status = 'PENDING' WHERE status = 'UNKNOWN';

CREATE INDEX ix_refund_item_order_item ON refund_item (order_item_id);
