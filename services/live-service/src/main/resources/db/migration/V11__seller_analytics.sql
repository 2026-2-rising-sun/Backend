-- 판매자 콘솔 방송 통계. 입장·공유·알림 상호작용을 추가하고, 귀속 주문의 수량·결제 묶음과 방송 시간 내 거래를 남긴다.
-- 새 유형은 상품·프로모션을 가리키지 않는다(V10 의 PRODUCT_%·PROMOTION_% CHECK 가 그대로 강제한다).
ALTER TABLE broadcast_interaction DROP CONSTRAINT broadcast_interaction_type_check;
ALTER TABLE broadcast_interaction ADD CONSTRAINT broadcast_interaction_type_check CHECK (type IN (
    'PRODUCT_IMPRESSION','PRODUCT_DETAIL_CLICK','PRODUCT_BUY_CLICK',
    'PROMOTION_IMPRESSION','PROMOTION_CLICK','PROMOTION_CLOSE','PROMOTION_CLAIM',
    'BROADCAST_ENTER','SHARE','ALERT_SUBSCRIBE','ALERT_UNSUBSCRIBE'));

ALTER TABLE broadcast_attributed_order ADD COLUMN quantity INTEGER NOT NULL DEFAULT 1 CHECK (quantity > 0);
ALTER TABLE broadcast_attributed_order ADD COLUMN payment_group_number VARCHAR(64);

-- 시청 여부와 무관하게 방송 시간 중 결제된 방송 상품 주문.
CREATE TABLE broadcast_window_order (
    broadcast_id BIGINT NOT NULL REFERENCES broadcast(id),
    order_number VARCHAR(64) NOT NULL,
    payment_group_number VARCHAR(64) NOT NULL,
    member_id VARCHAR(36) NOT NULL,
    product_id BIGINT NOT NULL,
    amount BIGINT NOT NULL CHECK (amount >= 0),
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    paid_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (broadcast_id, order_number)
);
CREATE INDEX idx_window_order_product ON broadcast_window_order(product_id, paid_at);
-- 판매자 상품에서 본인 방송을 찾고, 결제 상품이 연결된 방송을 찾는다.
CREATE INDEX idx_broadcast_product_product ON broadcast_product(product_id);
-- 귀속 주문의 결제 묶음이 방송 쿠폰을 썼는지 확인한다.
CREATE INDEX idx_coupon_use_payment_group ON broadcast_promotion_coupon_use(payment_group_number);
-- 시청 분을 브라우저 단위로 접는 통계 조회를 index-only scan 으로 처리한다(행 수가 가장 큰 분석 테이블).
CREATE INDEX idx_watch_minute_viewer ON viewer_watch_minute(broadcast_id, viewer_id, member_id);
