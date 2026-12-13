ALTER TABLE cart_item
    DROP CONSTRAINT cart_item_pkey,
    DROP CONSTRAINT uk_cart_member_sku,
    DROP COLUMN id,
    ADD CONSTRAINT cart_item_pkey PRIMARY KEY (member_id, sku_id);
