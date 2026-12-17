# 주문과 결제 흐름

Core는 주문·재고·쿠폰을, Payment는 결제 실행과 원장을 맡는다. 두 서비스는 주문번호로만 연결하며 Core는 결제 ID나 결제키를 저장하지 않는다.

## 주문 상태

| 출발 | 도착 | 조건·처리 |
|---|---|---|
| (없음) | DRAFT | 상품 화면이나 장바구니에서 주문서를 만든다. 재고와 쿠폰을 잡지 않는다. |
| DRAFT | PENDING | 결제하기를 누르면 재고와 쿠폰을 예약하고 10분 안에 결제하게 한다. |
| PENDING | DRAFT | 고객이 품목이나 쿠폰을 바꾸면 예약을 풀고 새 주문번호를 발급한다. |
| PENDING | PROCESSING | 토스 인증을 마치면 Payment에 승인을 한 번 요청하고 최대 5분 동안 결과를 확인한다. |
| PROCESSING | PAID | 승인이 확인되면 예약한 재고를 차감하고 쿠폰을 사용 처리하며, 장바구니 주문이면 구매한 SKU를 장바구니에서 지운다. |
| PROCESSING | PENDING | 승인이 거절되고 10분 기한이 남았으면 예약을 유지한 채 다시 결제할 수 있다. |
| PENDING | EXPIRED | 10분 안에 승인을 요청하지 않으면 예약을 푼다. |
| PROCESSING | EXPIRED | 거절됐는데 10분이 지났거나, 5분 동안 결과를 모르면 예약을 푼다. 결과를 모르는 경우에는 Payment에 보상을 함께 요청한다. |

## 결제 한 번의 순서

1. 고객이 화면에 보이는 금액과 함께 결제하기를 요청한다. 그사이 가격이나 쿠폰이 바뀌어 금액이 다르면 예약하지 않고 현재 금액을 알려 준다.
2. Core가 예약을 커밋한 뒤 Payment에 결제 생성을 요청하고 결제창 정보를 받는다. 이미 결제가 있으면 결제창만 새로 연다.
3. 고객이 토스에서 인증하면 Core가 주문을 PROCESSING으로 바꾸고 커밋한 뒤 Payment에 승인을 요청한다.
4. 응답에 따라 주문을 확정한다.

외부 호출 중에는 DB 트랜잭션을 열지 않는다. 같은 승인 요청이 두 번 와도 먼저 온 요청만 Payment를 호출한다.

| Payment 응답 | Core의 판단 |
|---|---|
| 200 APPROVED | 결제 성공 |
| 422 DECLINED | 결제 거절. 사유를 화면에 보여 준다 |
| PG에 요청하기 전에 거절한 오류(금액 불일치, 만료된 결제창, PG 이용 불가 등) | 결제되지 않았으므로 거절로 처리한다 |
| 응답 없음, 202, 그 밖의 오류 | 결과를 모름. PROCESSING을 유지한다 |

## 결과를 모를 때

승인 응답을 받지 못해도 실제로는 결제됐을 수 있어 실패로 바꾸지 않는다.

- Core가 15초마다 Payment에 저장된 결과를 조회한다. 승인을 다시 요청하지는 않는다.
- 5분 안에 승인이 확인되면 PAID, 거절이 확인되면 PENDING이나 EXPIRED가 된다.
- 5분이 지나면 주문을 EXPIRED로 끝내고 예약을 푼다. 같은 트랜잭션에서 시스템 보상 요청을 저장한다. 실제로 결제됐다면 Payment가 [환불](refund.md)한다.
- 주문 내역에서는 이런 주문을 `paymentUnconfirmed=true`로 구분한다. 만료된 주문은 나중에 승인이 확인돼도 다시 살아나지 않는다.

기한이 지난 주문은 10초마다 찾아 처리한다. 고객 요청이 먼저 들어와도 같은 규칙으로 기한을 먼저 확인한다.

## 동시에 일어날 때

- 주문 행을 먼저 잠그고 SKU, 쿠폰을 ID 순서로 잠근다.
- 마지막 재고를 두 사람이 동시에 결제하면 먼저 잠근 주문만 예약하고 다른 주문은 DRAFT로 남는다.
- 이전 승인 시도의 거절이 늦게 도착해도 새 시도의 상태를 바꾸지 않는다.

## 남은 구현 갭

- 실제 토스 결제창과 승인은 아직 확인하지 않았다. 로컬에서는 토스 대역으로 확인했다.
- 주문·결제 완료 알림 이벤트는 새 Core가 보내지 않는다.

[주문 모듈](../services/commercecore/order/overview.md) · [주문 ERD](../services/commercecore/order/erd.md) · [Payment](../services/payment/overview.md) · [OrderCheckoutService](../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/order/service/OrderCheckoutService.java) · [OrderPaymentService](../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/order/service/OrderPaymentService.java)
