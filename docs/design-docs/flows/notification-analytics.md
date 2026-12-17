# 알림과 분석 이벤트

> 상태: 목표 설계, 구현 전. 계약은 먼저 정했고 생산자와 소비자는 아직 바꾸지 않았다. 구현한 부분부터 이 문서의 상태를 고친다.

Core와 Payment에서 일어난 일을 알림과 지표에 쓰는 흐름이다. 이전 주문 이벤트(`commerce.payment-group.v1`)는 보내는 곳이 없어져 지우고 새로 설계했다.

## 누가 무엇을 하나

| 서비스 | 하는 일 |
|---|---|
| Core | 주문·쿠폰·SKU 이벤트를 보낸다 |
| Payment | 승인 시도의 결과와 환불 결과를 보낸다 |
| Analytics(새 서비스) | 화면의 행동 기록을 받아 Kafka로 보낸다. 판매자 지표 API는 ClickHouse를 조회해 답한다. DB를 두지 않는다 |
| Notification | 필요한 이벤트만 골라 알림함에 저장한다. 화면은 30초마다 조회한다 |
| ClickHouse | Kafka에서 이벤트를 직접 읽어 저장한다. 지표 정의는 뷰에 둔다. Grafana는 ClickHouse를 직접 조회한다 |

Catalog는 이벤트를 보내지 않는다. 상품 이름이나 카테고리가 필요한 쪽이 Catalog에 HTTP로 물어본다.

## 토픽

| 토픽 | 생산 | 소비 | 계약 |
|---|---|---|---|
| `commerce.orders.v1` (신규) | Core | ClickHouse, Notification | [주문](../../../contracts/events/commerce-orders.yaml) |
| `commerce.coupon-info.v1` | Core | ClickHouse, Catalog, Notification | [쿠폰](../../../contracts/events/commerce-coupon-info.yaml) |
| `commerce.catalog.sku-changes.v1` | Core | Catalog, Notification | [SKU](../../../contracts/events/commerce-catalog-sku-changes.yaml) |
| `analytics.behavior.v1` (신규) | Analytics | ClickHouse | [행동 기록](../../../contracts/events/analytics-behavior.yaml) |
| `commerce.refund.requests.v1` | Core | Payment | [환불 요청](../../../contracts/events/commerce-refund-requests.yaml) |
| `payment.refund.results.v1` | Payment | Core, ClickHouse | [환불 결과](../../../contracts/events/payment-refund-results.yaml) |
| `payment.execution.results.v1` | Payment | ClickHouse | [승인 결과](../../../contracts/events/payment-execution-results.yaml) |

`catalog.behavior.v1`은 수집 API를 Analytics로 옮길 때, `commerce.payment-group.v1`은 Notification의 수신 코드를 지울 때 함께 없앤다.

## 알림

| 알림 | 이벤트 |
|---|---|
| 결제 완료 | OrderPaid |
| 결제 실패 | OrderPaymentDeclined. 거절 사유를 함께 보여 준다 |
| 결제 기한 만료 | OrderExpired |
| 환불 완료 | OrderRefunded |
| 쿠폰 발급 | CouponIssued |
| 재입고 | SkuRestocked. 신청한 회원에게 한 번 알리고 신청을 지운다 |

- 거절을 확인했을 때 결제 기한도 지났으면 OrderPaymentDeclined 하나만 보낸다. 둘 다 보내면 알림이 두 번 간다.
- 상품 이름은 이벤트에 있는 값을 그대로 쓴다. 이름이 나중에 바뀌어도 이미 보낸 알림은 고치지 않는다.

## 재입고

가용 재고가 0에서 양수로 바뀌면 재입고로 본다. 판매자가 재고를 늘렸든, 환불이나 예약 해제로 돌아왔든 고객이 다시 살 수 있다는 점은 같다.

| 상황 | 처리 |
|---|---|
| 재고가 0에서 양수가 됨 | SKU에 표시만 남긴다 |
| 배치가 표시된 SKU를 찾음 | Catalog에서 이름을 조회하고 이벤트를 저장한 뒤 표시를 지운다 |
| 배치 전에 다시 품절되거나 판매가 끝남 | 보내지 않고 표시를 지운다 |
| Catalog가 응답하지 않음 | 표시를 남겨 다음 배치에서 다시 시도한다 |

신청은 상품이 아니라 SKU 단위다. 신청할 때 품절인지는 확인하지 않는다.

## 지표의 기준

| 지표 | 기준 이벤트 | 이유 |
|---|---|---|
| 매출, 판매 순위, 쿠폰 사용 | Core 주문 이벤트 | 주문이 확정되고 취소되는 시점을 Core가 정한다 |
| PG 성공률, 실패 사유, 결과 불명 | Payment 승인 이벤트 | PG를 부른 결과는 Payment만 안다 |
| 방문, 상품 조회, 구매 클릭 | 행동 기록 | 서버에 남지 않는 화면 동작이다 |

- 같은 승인 시도가 결과 불명이었다가 확정되면 확정 결과로 센다. 조회 결과 결제가 취소로 끝난 시도는 불명으로 남는다.
- PG에 요청이 나가지 않은 시도는 성공률에 넣지 않는다.
- 카테고리는 이벤트에 싣지 않는다. ClickHouse가 Catalog에서 주기적으로 읽어 붙인다. Catalog가 멈춰도 매출 조회는 되도록 카테고리 지표에서만 쓴다.
- 판매자 지표 API는 토큰의 판매자 ID로만 조회한다.

## 실패와 중복

| 상황 | 처리 |
|---|---|
| 같은 이벤트가 다시 옴 | Notification은 이벤트 ID와 회원 ID로, ClickHouse 뷰는 이벤트 ID로 한 번만 센다 |
| 모르는 이벤트나 필드가 옴 | 건너뛴다 |
| 쓰는 필드가 없거나 잘못됨 | Notification은 DLT로, ClickHouse는 적재 실패 테이블로 보낸다 |
| Analytics가 Kafka에 저장하지 못함 | 503으로 답하고, 화면은 같은 이벤트 ID로 한 번 더 보낸다. 그래도 실패하면 버린다 |
| ClickHouse가 멈춤 | 이벤트는 Kafka에 남고 복구 뒤 이어서 읽는다. 판매자 지표 API는 503으로 답한다 |

주문별 순서는 Core의 Outbox relay가 한 인스턴스일 때만 지켜진다. 이벤트를 바꾸는 규칙은 [계약 기준](../../guides/contracts.md#이벤트-필수-절차)을 따른다.

[주문·결제](order-payment.md) · [환불](refund.md) · [행동 로그](behavior-log.md) · [Catalog 동기화](catalog-sync.md)
