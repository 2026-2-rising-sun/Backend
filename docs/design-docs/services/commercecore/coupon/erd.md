# 쿠폰 모듈 ERD

상태: 회원·판매자 API와 쿠폰 이벤트 구현

<!-- visual: relations -->

[주문·환불 ERD](../order/erd.md) · [API 계약](../../../../../contracts/api/commercecore-service.yaml)

쿠폰 정의는 판매자가 만든 발급 조건이고, 회원 쿠폰은 회원이 받은 한 장이다. 한 장은 주문 품목 하나에 쓴다.

## 관계

| 출발 | 도착 | 관계 |
|---|---|---|
| coupon_definition | coupon_target | 쿠폰 1 : 적용 대상 SKU N. FK 없음 |
| coupon_definition | member_coupon | 쿠폰 1 : 회원이 받은 쿠폰 N. FK 없음 |
| coupon_target | sku | 할인할 수 있는 SKU. FK 없음 |
| order_item | member_coupon | 품목에 적용한 쿠폰. 쿠폰에는 주문 정보를 저장하지 않는다 |

## coupon_definition

| 필드 | 의미 |
|---|---|
| seller_id, name, fixed_discount | 판매자, 이름, 할인액 |
| issuance_limit, issued_count | 발급 한도와 발급한 수량 |
| starts_at, ends_at | 발급 기간. 시작 시각은 포함하고 종료 시각은 포함하지 않는다 |
| expires_at | 사용 기한. 이 시각부터 쓸 수 없다 |

등록한 쿠폰은 수정할 수 없다. 이름이나 할인액이 바뀌지 않으므로 이미 받은 회원의 조건도 그대로다.

Catalog에는 상품 화면에 표시할 정보를 이벤트와 내부 조회로 전달한다. 대상 SKU는 상품 ID로 바꾸고, `snapshotVersion`은 저장하지 않고 수량이 남아 있으면 1, 소진되면 2로 계산한다. 표시 정보가 바뀌는 때가 소진되는 순간뿐이기 때문이다.

## coupon_target

(coupon_id, sku_id)가 기본 키다. 대상은 쿠폰을 만든 판매자의 SKU여야 하며 한 쿠폰에 100개까지 지정한다.

## member_coupon

(coupon_id, member_id)가 유일하므로 한 회원은 같은 쿠폰을 한 장만 받는다.

| 바꾸는 시점 | 상태 변화 |
|---|---|
| 결제하기 | AVAILABLE → RESERVED |
| 결제 확정 | RESERVED → USED |
| 주문 수정·만료 | RESERVED → AVAILABLE |
| 품목 전량 환불 성공 | USED → AVAILABLE. 사용 기한은 늘리지 않는다 |

만료는 상태로 저장하지 않고 expires_at과 비교해 판단한다. 내 쿠폰 조회에서는 사용하지 않은 만료 쿠폰을 EXPIRED로 보여 준다. 주문에 적용할 때는 주문과 같은 시각을, 발급할 때는 쿠폰 정의를 잠근 뒤의 DB 시각을 쓴다.

결제하기 때 쿠폰을 쓸 수 없으면 주문서를 그대로 두고 거절한다. 고객이 모르는 사이 결제 금액이 오르지 않도록 쿠폰을 자동으로 빼지 않는다.

## 근거

- 엔티티: [CouponDefinition](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/coupon/entity/CouponDefinition.java) · [CouponTarget](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/coupon/entity/CouponTarget.java) · [MemberCoupon](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/coupon/entity/MemberCoupon.java)
- DDL: [쿠폰](../../../../../services/commercecore-service/src/main/resources/db/migration/V2026121304__coupon.sql) · [회원 ID 형식](../../../../../services/commercecore-service/src/main/resources/db/migration/V2026121306__canonical_member_ids.sql) · [판매자 ID 형식](../../../../../services/commercecore-service/src/main/resources/db/migration/V2026121308__canonical_seller_ids.sql)
