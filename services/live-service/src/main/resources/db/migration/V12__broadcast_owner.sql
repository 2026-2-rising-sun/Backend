-- 방송 소유 판매자. 등록 요청의 회원 ID 이며 이후 바뀌지 않는다. 기존 행은 소유자를 추정하지 않고 비워 둔다(판매자 공동 관리).
ALTER TABLE broadcast ADD COLUMN seller_id VARCHAR(36);
CREATE INDEX idx_broadcast_seller_started ON broadcast(seller_id, started_at DESC, id DESC);
