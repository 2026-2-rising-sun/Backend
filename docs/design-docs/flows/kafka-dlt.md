# 환불 결과를 처리하지 못했을 때(DLT)

Core의 환불 결과 소비자(`payment.refund.results.v1`)에 적용한다. 공통 구현은 [ConsumerErrorHandlers](../../../common-module/src/main/java/com/shoppinglive/common/kafka/ConsumerErrorHandlers.java)이고 Payment의 환불 요청 소비자도 같은 규칙을 쓴다.

| 실패 | 처리 |
|---|---|
| DB 연결 장애·timeout | 1초 간격으로 복구될 때까지 다시 처리한다. DLT로 보내지 않는다. |
| 형식 오류, 계약 위반, 저장한 요청과 맞지 않는 결과 | 재시도하지 않고 `payment.refund.results.v1.commercecore.dlt`로 보낸다. |
| 그 밖의 실패 | 간격을 늘려 5번 다시 처리한 뒤 DLT로 보낸다. |
| DLT 전송 실패 | 원본 offset을 넘기지 않고 같은 메시지를 다시 처리한다. |

로그의 `EVENT_SENT_TO_DLT`에 토픽, partition, offset, 원인이 남는다. DLT 토픽은 Infra에서 만든다. 토픽이 없으면 전송이 실패해 해당 partition이 멈추므로 실행 전에 있는지 확인한다.

## 처리 순서

1. 로그와 DLT 헤더의 예외 메시지로 원인을 확인한다.
2. 원인을 고친 뒤 한 건이면 DLT 메시지를 키와 본문 그대로 원본 토픽에 다시 보낸다. 여러 건이면 소비자 그룹 `commercecore-refund-results-v2`의 offset을 되감는다.
3. 대상이 없는 메시지를 버릴 때는 원본 위치와 판단 근거를 남긴다.

같은 결과를 다시 받아도 이미 확정한 환불은 바뀌지 않으므로 재고와 쿠폰이 두 번 되돌아가지 않는다.

[주문과 결제](order-payment.md) · [환불](refund.md)
