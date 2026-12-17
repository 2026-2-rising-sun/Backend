-- 표기만 다른 UUID는 같은 판매자다. UUID가 아닌 값이 있으면 전체를 롤백해 잘못된 판매자로 정산하지 않게 한다.
UPDATE sku SET seller_id = lower(seller_id) WHERE seller_id <> lower(seller_id);
UPDATE coupon_definition SET seller_id = lower(seller_id) WHERE seller_id <> lower(seller_id);

ALTER TABLE sku ADD CONSTRAINT ck_sku_seller_id
    CHECK (seller_id COLLATE "C" ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$');
ALTER TABLE coupon_definition ADD CONSTRAINT ck_coupon_definition_seller_id
    CHECK (seller_id COLLATE "C" ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$');
