# 환불 흐름

Core가 환불할 수 있는지 판단하고 Payment가 실제 환불을 실행한다. 두 서비스는 Kafka 이벤트로만 주고받는다.

| 구분 | 시작 | 요청 ID | 끝난 뒤 Core의 처리 |
|---|---|---|---|
| 고객 환불 | 고객이 결제한 품목과 수량을 골라 신청 | `refund-{주문번호}-{번호}` | 재고와 쿠폰을 되돌리고 품목 상태를 바꾼다 |
| 시스템 보상 | 결제 결과를 모르는 주문이 만료됨 | `comp-{주문번호}` | 없음. 만료할 때 이미 예약을 풀었다 |

## 고객 환불

| 출발 | 도착 | 조건·처리 |
|---|---|---|
| (없음) | PENDING | 결제 확정부터 168시간 안이고 남은 수량이 있으면 접수한다. 요청과 이벤트를 같은 트랜잭션에 저장한다. |
| PENDING | SUCCEEDED | 환불한 수량만큼 재고를 되돌린다. 품목을 모두 환불했으면 쿠폰도 원래 기한 그대로 되돌린다. |
| PENDING | FAILED | 요청만 실패로 끝낸다. 고객은 새 멱등 키로 다시 신청할 수 있다. |

같은 티셔츠 2개를 사고 1개를 환불하면 티셔츠 품목은 PARTIALLY_REFUNDED가 되고, 나머지도 환불하면 REFUNDED가 된다. 주문 상태는 계속 PAID다.

- 결과를 기다리는 수량은 다시 신청할 수 없다. 남은 다른 수량은 기다리지 않고 신청할 수 있다.
- 나누어떨어지지 않는 금액은 먼저 접수한 수량에 1원씩 더 배정해 합계가 결제 금액과 같다.
- 같은 멱등 키로 같은 내용을 다시 보내면 기존 접수를 돌려주고, 내용이 다르면 거절한다.

## 이벤트

| 출발 | 도착 | 조건·처리 |
|---|---|---|
| Core | Payment | `commerce.refund.requests.v1`. 주문번호, 환불 금액, 판매자별 금액을 보낸다. Payment는 주문번호로 결제를 찾는다. |
| Payment | Core | `payment.refund.results.v1`. 성공·실패가 확정됐을 때만 보낸다. |

두 토픽 모두 Kafka 키는 주문번호다. 계약 원본은 [요청](../../../contracts/events/commerce-refund-requests.yaml)과 [결과](../../../contracts/events/payment-refund-results.yaml)다.

Core는 요청 ID가 `refund-`로 시작하는 결과만 처리한다. 주문번호, 품목, 금액이 저장한 요청과 맞아야 반영한다.

| 받은 결과 | 처리 |
|---|---|
| 처음 받은 성공·실패 | 반영한다 |
| 이미 반영한 결과와 같음 | 아무것도 바꾸지 않는다 |
| 저장한 요청과 다르거나 반대 결과 | 재시도하지 않고 [DLT](../../runbooks/kafka-dlt.md)로 보낸다 |
| DB 장애 | 복구될 때까지 다시 처리한다 |

## 결과가 늦을 때

Payment는 토스 환불을 24시간까지 자동으로 다시 시도한다. Core는 결과가 올 때까지 PENDING을 유지한다. 임의로 실패 처리하면 실제로는 환불된 건을 다시 환불할 수 있기 때문이다. 25시간이 넘은 요청이 있으면 1시간마다 건수와 가장 오래된 요청 ID를 경고 로그로 남긴다.

24시간 뒤에도 멈춘 환불을 사람이 확정하는 방법은 아직 없다.

[주문 ERD](../services/commercecore/order/erd.md) · [Payment 환불 실행](../services/payment/overview.md#payment-환불-실행) · [RefundService](../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/refund/service/RefundService.java) · [RefundResultListener](../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/refund/event/RefundResultListener.java)
