# CommerceCore 전체 테이블

테이블 11개가 있다. DB FK는 쓰지 않고 ID로만 연결한다. 열과 제약은 모듈별 ERD와 마이그레이션이 원본이다.

| 모듈 | 테이블 | 기본 키 | 처음 만든 마이그레이션 |
|---|---|---|---|
| [SKU](sku/erd.md) | sku | sku_id (Catalog가 발급) | [V2026121301](../../../../services/commercecore-service/src/main/resources/db/migration/V2026121301__sku_event_outbox.sql) |
| [Cart](cart/erd.md) | cart_item | member_id, sku_id | [V2026121302](../../../../services/commercecore-service/src/main/resources/db/migration/V2026121302__cart_item.sql) |
| [Order](order/erd.md) | orders, order_item | id | [V2026121303](../../../../services/commercecore-service/src/main/resources/db/migration/V2026121303__orders.sql) |
| [Coupon](coupon/erd.md) | coupon_definition, coupon_target, member_coupon | coupon_id / coupon_id, sku_id / id | [V2026121304](../../../../services/commercecore-service/src/main/resources/db/migration/V2026121304__coupon.sql) |
| [환불](order/erd.md) | refund_request, refund_item | id / refund_request_id, order_item_id | [V2026121305](../../../../services/commercecore-service/src/main/resources/db/migration/V2026121305__customer_refunds.sql) |
| [공통 Outbox](../common-module/outbox.md) | event_outbox | id | [V2026121301](../../../../services/commercecore-service/src/main/resources/db/migration/V2026121301__sku_event_outbox.sql) |

## 모듈 사이의 관계

| 출발 | 도착 | 관계 |
|---|---|---|
| cart_item | sku | 담은 SKU |
| coupon_target | sku | 쿠폰을 쓸 수 있는 SKU |
| order_item | sku | 구매한 SKU. 주문 당시 단가는 order_item에 따로 저장한다 |
| order_item | member_coupon | 품목에 적용한 쿠폰 |
| refund_item | order_item | 환불할 품목과 수량 |

이전 Core의 DB와는 이름이 같고 구조가 다른 테이블이 있다. 이 마이그레이션은 빈 DB에서 시작하며 이전 DB에 그대로 적용할 수 없다.
