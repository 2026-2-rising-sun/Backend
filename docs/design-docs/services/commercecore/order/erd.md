# 주문·환불 모듈 ERD

상태: CommerceCore 2~3단계 구조 구현 · 공개 HTTP API와 Payment 연결 완료 · 실제 토스 연결은 확인 전

<!-- visual: relations -->

[결정 이유](../../../../adr/0331-order-snapshot-lifecycle.md) · [쿠폰 ERD](../coupon/erd.md) · [장바구니 ERD](../cart/erd.md) · [이전 구조 설명](overview.md)

주문 한 건이 여러 SKU를 품목으로 가진다. 환불은 주문을 바꾸지 않고 별도 요청으로 저장하며, 성공한 수량만 품목 상태에 반영한다. Payment와는 주문번호로만 연결하고 결제 ID나 결제키는 저장하지 않는다.

## 관계

| 출발 | 도착 | 관계 |
|---|---|---|
| orders | order_item | 주문 1 : 품목 N. FK 없음 |
| order_item | sku | 구매한 SKU. FK 없음 |
| order_item | member_coupon | 품목에 적용한 쿠폰. 품목이 취소되거나 전량 환불되면 비운다. FK 없음 |
| refund_request | refund_item | 환불 요청 1 : 환불 품목 N. FK 없음 |
| refund_item | order_item | 환불할 품목과 수량. FK 없음 |

## orders

| 필드 | 의미 |
|---|---|
| order_number | Payment와 공유하는 주문번호. 결제 대기 주문을 수정하면 새로 발급한다 |
| member_id, request_key | 같은 회원이 같은 키로 다시 요청하면 기존 주문을 반환한다 (유일 제약) |
| is_cart_order | 결제가 확정되면 장바구니에서 구매한 SKU를 지울지 정한다 |
| status | 아래 상태 표 |
| total_amount, discount_amount | 상품 금액 합계와 쿠폰 할인 합계 |
| expires_at | 승인을 요청할 수 있는 기한. 주문서(DRAFT)에는 없다 |
| processing_expires_at | 승인 결과를 기다리는 기한 |
| paid_at | Core가 결제를 확정한 시각. 환불 가능 기간 168시간의 시작이다 |

| 상태 | 의미 | 다음 상태 |
|---|---|---|
| DRAFT | 주문서. 재고와 쿠폰을 예약하지 않는다 | PENDING |
| PENDING | 결제하기를 눌러 10분 동안 예약한 상태 | DRAFT(수정), PROCESSING(승인 요청), EXPIRED |
| PROCESSING | 승인을 요청하고 최대 5분 동안 결과를 확인하는 상태 | PAID, PENDING(거절), EXPIRED |
| PAID | 구매 확정 | 없음. 환불 진행은 품목 상태로 계산한다 |
| EXPIRED | 예약을 풀고 종료. 승인 결과를 몰랐다면 환불 요청도 함께 저장한다 | 없음 |

CANCELLED는 이전에 취소된 주문을 조회하기 위해 남겨 둔 상태다.

## order_item

| 필드 | 의미 |
|---|---|
| order_id, sku_id | 주문과 SKU. 한 주문에 같은 SKU를 두 번 담을 수 없으며 DB 제약이 아니라 앱에서 확인한다 |
| product_version | 주문 당시 상품 정보의 버전 |
| quantity, unit_price, discount_amount | 주문 당시 수량, 단가, 품목 할인액 |
| member_coupon_id | 적용한 쿠폰. 여러 주문서가 같은 쿠폰을 고를 수 있고, 결제하기를 먼저 누른 주문만 예약한다 |
| status | PENDING, PAID, CANCELLED, PARTIALLY_REFUNDED, REFUNDED |

## refund_request

| 필드 | 의미 |
|---|---|
| member_id, idempotency_key | 같은 키로 다시 신청하면 기존 접수를 반환한다 (유일 제약) |
| request_fingerprint | 같은 키로 다른 내용을 보냈는지 확인하는 값 |
| status | PENDING → SUCCEEDED 또는 FAILED. 확정된 결과는 바뀌지 않는다 |

PENDING과 SUCCEEDED인 수량은 다시 환불할 수 없다. 결과가 오지 않아도 실제로는 환불됐을 수 있으므로 자동으로 실패 처리하지 않고, 25시간이 지나면 로그로 알린다.

## refund_item

| 필드 | 의미 |
|---|---|
| refund_request_id, order_item_id | 기본 키. 품목별 합산을 위해 order_item_id 인덱스를 따로 둔다 |
| quantity, refund_amount | 환불 수량과 쿠폰 할인을 나눈 환불 금액 |

## 환불 이벤트

| 방향 | 토픽 | 내용 |
|---|---|---|
| Core → Payment | commerce.refund.requests.v1 | 주문번호, 금액, 판매자별 금액. 환불 접수와 같은 트랜잭션에 저장한다 |
| Payment → Core | payment.refund.results.v1 | 확정 결과. 성공이면 재고, 쿠폰, 품목 상태를 한 트랜잭션에서 되돌린다 |

고객 환불의 요청 ID는 `refund-{주문번호}-{환불 요청 번호}`, 승인 결과를 모른 채 만료한 주문의 보상은 `comp-{주문번호}`다. 저장된 요청과 맞지 않는 결과는 재시도하지 않고 `payment.refund.results.v1.commercecore.dlt`로 보낸다.

결과를 반영할 때는 환불 요청, 품목, SKU, 쿠폰 순서로 잠근다.

## 근거

- 엔티티: [Order](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/order/entity/Order.java) · [OrderItem](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/order/entity/OrderItem.java) · [RefundRequest](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/refund/entity/RefundRequest.java) · [RefundItem](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/refund/entity/RefundItem.java)
- DDL: [주문](../../../../../services/commercecore-service/src/main/resources/db/migration/V2026121303__orders.sql) · [환불](../../../../../services/commercecore-service/src/main/resources/db/migration/V2026121305__customer_refunds.sql) · [결제하기 시점 예약](../../../../../services/commercecore-service/src/main/resources/db/migration/V2026121309__reserve_on_checkout.sql) · [환불의 Payment 연결](../../../../../services/commercecore-service/src/main/resources/db/migration/V2026121310__refund_payment_connection.sql)
