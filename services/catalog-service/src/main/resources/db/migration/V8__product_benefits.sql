-- 상품 카드 혜택 문구(세일, 무료배송, 배송 유형)의 근거 값. 모르는 값은 null 로 두고 화면은 문구를 숨긴다.
-- original_price 는 할인 전 원래 가격(원), delivery_type 은 DAWN(새벽도착) 또는 TODAY(오늘출발)다.
ALTER TABLE product ADD COLUMN original_price BIGINT CHECK (original_price >= 0);
ALTER TABLE product ADD COLUMN free_shipping BOOLEAN;
ALTER TABLE product ADD COLUMN delivery_type VARCHAR(16) CHECK (delivery_type IN ('DAWN', 'TODAY'));
