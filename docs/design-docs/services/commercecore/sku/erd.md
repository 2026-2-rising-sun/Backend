# SKU ERD

| 열 | 의미 |
|---|---|
| sku_id | 기본 키. Catalog가 발급한 값을 그대로 쓴다 |
| product_id | Catalog의 상품 ID. 한 상품에 SKU가 여러 개 있을 수 있다 |
| seller_id | 판매자 UUID(소문자) |
| price | 현재 판매가. 1원 이상 |
| available | 주문할 수 있는 수량. 0 이상 |
| reserved | 결제를 기다리는 주문이 예약한 수량. 0 이상 |
| is_sale_ended | 판매 종료 여부 |
| price_version | 가격이 바뀔 때마다 1씩 늘어난다 |
| inventory_version | 주문할 수 있는 수량이 바뀔 때마다 늘어난다 |
| inventory_dirty | 아직 Catalog로 보내지 않은 재고 변경이 있는지 표시한다 |

| 출발 | 도착 | 관계 |
|---|---|---|
| sku | Catalog product | 상품 1 : SKU N. 서비스가 달라 ID만 저장한다 |
| cart_item, coupon_target, order_item | sku | 같은 DB지만 FK를 두지 않는다 |

`idx_sku_pending_inventory`는 아직 보내지 않은 재고 변경만 찾는 부분 인덱스다.

DDL: [V2026121301](../../../../../services/commercecore-service/src/main/resources/db/migration/V2026121301__sku_event_outbox.sql), 판매자 ID 형식은 [V2026121308](../../../../../services/commercecore-service/src/main/resources/db/migration/V2026121308__canonical_seller_ids.sql)
