-- 알림과 지표에 쓸 주문 당시 이름. 이 컬럼을 추가하기 전에 만든 주문은 NULL이다.
ALTER TABLE order_item ADD COLUMN product_name VARCHAR(100);
ALTER TABLE order_item ADD COLUMN option_name TEXT;
