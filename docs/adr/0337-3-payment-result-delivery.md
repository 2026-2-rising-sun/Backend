# ADR 0337-3: 결제 결과는 outbox 이벤트로 알리고 판단은 Commerce가 한다

결정 상태: 채택. 2026-12 재설계로 승인 결과는 조회로 받는다(아래 정정).
구현 상태: 완료. 수용 기준은 Payment 테스트 `@DisplayName`의 ID(`PAY-EVENT-*`·`REF-*`)로 찾는다.
관련 자료: [주문·결제 흐름](../design-docs/flows/order-payment.md) · [환불 흐름](../design-docs/flows/refund.md) · [환불 요청 계약](../../contracts/events/commerce-refund-requests.yaml) · [환불 결과 계약](../../contracts/events/payment-refund-results.yaml)

## 문제

승인 결과는 동기 응답, 지연 응답(202 뒤), 결과 불명 복구로 늦게 확정될 수 있다. 주문이 이미 만료·취소된 뒤 승인이 확정되면 돈만 빠져나간다.

## 결정과 대안

- Payment는 상태 변경과 같은 트랜잭션에서 공통 outbox에 이벤트를 쓴다. 받는 쪽은 업무 키(UNIQUE·조건부 UPDATE)로 한 번만 반영한다.
- Payment는 "토스에서 승인됐다"는 사실만 알린다. 주문을 결제 완료로 바꿀지 환불할지는 주문 상태를 가진 Commerce가 판단한다(코레오그래피 Saga).
- Payment는 주문 만료·취소 이벤트를 구독하지 않는다. 자기 만료 시각으로 CREATED 결제를 닫는다.
- 고객 환불과 시스템 보상은 모두 `commerce.refund.requests.v1`의 `RefundRequested` 하나로 오고 `purpose`(USER_REFUND·SYSTEM_COMPENSATION)로 구분한다(#384). Payment는 `payment.refund.results.v1`의 `RefundResultRecorded`로 확정 결과(SUCCEEDED·FAILED·NO_CHARGE)만 답하고 UNKNOWN은 보내지 않는다. 같은 `refundRequestId`에 다른 본문이 오면 결과를 보내지 않는다. 필드 의미는 계약 원본을 따른다.
  - 정정(2026-12 재설계): 새 Core는 승인 결과를 `payment.execution.results.v1` 이벤트로 받지 않는다. 승인 응답과, 결과를 모를 때 15초마다 Payment에 저장된 결과를 조회하는 방식으로 판단한다. 5분 안에 확인되지 않으면 주문을 만료하고 같은 트랜잭션에서 SYSTEM_COMPENSATION(APPROVAL_UNKNOWN) 요청을 저장한다. 만료된 주문은 나중에 승인이 확인돼도 살아나지 않고, 실제로 결제됐다면 이 보상 요청으로 환불된다. 그래서 늦은 승인을 따로 보내던 LATE_APPROVAL 요청은 새 Core가 쓰지 않는다. 요청에서 `paymentId`도 빠졌다(결제는 `orderRef`로 찾는다). Payment는 이전 Core 요청을 읽기 위해 두 값을 계속 받는다. 결과에는 요청 원문을 싣지 않는다.
- FAILED는 돈이 움직이지 않은 것이 확정된 경우에만 보낸다. 토스를 부르기 전 검증 실패와, 이전 호출이 없는 첫 호출의 명확한 거절이다. PG 장애로는 FAILED를 보내지 않고 UNKNOWN으로 조회하고 같은 멱등 키로 다시 요청한다. 실제로는 환불됐는데 FAILED를 받으면 Core가 같은 수량의 환불 신청을 다시 받아 두 번 환불할 수 있기 때문이다.
- 대안: 오케스트레이터 또는 Payment가 주문 상태를 판단. 판단 주체가 둘이 되어 택하지 않았다.

## 영향

- Core가 결과 불명 주문의 만료 보상을 빠뜨리면 환불이 누락된다. 만료와 보상 요청을 같은 트랜잭션에 저장해 막는다.
- `payment.execution.results.v1`은 Payment가 계속 발행하지만 지금 구독자가 없다.
- 남은 불일치는 거래 대사가 잡는다.
