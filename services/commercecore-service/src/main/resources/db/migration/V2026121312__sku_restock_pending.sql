-- 가용 재고가 0에서 양수로 바뀐 SKU를 배치가 찾아 재입고 이벤트를 저장할 때까지 표시한다.
ALTER TABLE sku ADD COLUMN restock_pending BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX idx_sku_pending_restock ON sku(sku_id) WHERE restock_pending;
