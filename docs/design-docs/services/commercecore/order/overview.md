# 주문과 환불

주문서를 만들고 결제·환불 결과를 주문, 재고, 쿠폰에 반영한다. 상태별 흐름은 [주문과 결제](../../../flows/order-payment.md)와 [환불](../../../flows/refund.md)에서 설명하고, 여기에는 모듈 안의 역할만 적는다.

[API](../../../../../contracts/api/commercecore-service.yaml) · [ERD](erd.md) · [결정 배경](../../../../adr/0331-order-snapshot-lifecycle.md)

## 화면 요청과 담당 코드

| 요청 | 담당 | 하는 일 |
|---|---|---|
| 주문서 생성·품목 변경 | OrderService | Catalog에서 주문할 수 있는 상품인지 확인하고 주문 당시 상품 버전과 단가를 저장한다 |
| 결제하기·승인 | OrderCheckoutService | Payment를 호출한다. DB 변경은 OrderPaymentService에 맡긴다 |
| 주문 상태와 예약 변경 | OrderPaymentService | 주문 상태, 재고, 쿠폰을 한 트랜잭션에서 바꾼다 |
| 주문 내역·상세 | OrderQueryService, OrderDetailService | 주문을 읽고 Catalog에서 주문 당시 버전의 이름과 사진을 한 번에 가져온다 |
| 환불 신청·조회 | RefundService, RefundQueryService | 환불 가능 여부를 확인하고 결과를 반영한다 |

## 정기 작업

| 작업 | 간격 | 하는 일 |
|---|---|---|
| OrderDeadlineScheduler | 10초 | 기한이 지난 주문을 만료한다 |
| OrderApprovalResultScheduler | 15초 | 결과를 모르는 승인을 Payment에서 조회한다 |
| PendingRefundScheduler | 1시간 | 25시간 넘게 결과가 없는 환불을 경고 로그로 남긴다 |

## 지키는 규칙

- 0원 주문은 만들 수 없다. 쿠폰으로 일부 품목이 0원이 되는 것은 허용한다.
- 주문 금액은 주문 당시 단가로 계산하고 나중에 가격이 바뀌어도 바뀌지 않는다.
- 결제한 주문은 취소하지 않고 환불한다. 결제 전 주문은 그대로 두면 만료된다.
- 쿠폰을 쓸 수 없게 된 주문은 결제하기에서 거절한다. 모르는 사이 금액이 오르지 않도록 쿠폰을 자동으로 빼지 않는다.

[구현 코드](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/order)
