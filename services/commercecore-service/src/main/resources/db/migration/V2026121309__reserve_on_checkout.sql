-- 주문서(DRAFT)는 예약 전이므로 결제 기한이 없고, 같은 쿠폰을 여러 주문서에서 고를 수 있다.
ALTER TABLE orders ALTER COLUMN expires_at DROP NOT NULL;
ALTER TABLE order_item DROP CONSTRAINT order_item_member_coupon_id_key;
