# 이벤트를 처리하지 못했을 때(DLT)

이벤트 소비자가 메시지를 DLT로 보냈을 때 쓰는 절차다. 실패를 어떻게 나누고 언제 DLT로 보내는지는 공통 [ConsumerErrorHandlers](../../common-module/src/main/java/com/shoppinglive/common/kafka/ConsumerErrorHandlers.java)에 있다.

| 소비자 | 원본 토픽 | 소비자 그룹 | DLT |
|---|---|---|---|
| Core 환불 결과 | `payment.refund.results.v1` | `commercecore-refund-results-v2` | `payment.refund.results.v1.commercecore.dlt` |
| Payment 환불 요청 | `commerce.refund.requests.v1` | `payment-refund-requests-v1` | `commerce.refund.requests.v1.payment.dlt` |
| Notification 주문 알림 | `commerce.orders.v1` | `notification-service` | `commerce.orders.v1.notification.dlt` |
| Notification 쿠폰 발급 알림 | `commerce.coupon-info.v1` | `notification-service` | `commerce.coupon-info.v1.notification.dlt` |
| Notification 재입고 알림 | `commerce.catalog.sku-changes.v1` | `notification-service` | `commerce.catalog.sku-changes.v1.notification.dlt` |
| Catalog 가격·재고 반영 | `commerce.catalog.sku-changes.v1` | `catalog-service` | `commerce.catalog.sku-changes.v1.catalog.dlt` |

## 시작 전 확인

- DLT 토픽은 Infra가 미리 만든다. 토픽이 없으면 DLT 전송이 실패하고, 원본 offset을 넘기지 않으므로 해당 partition이 멈춘다. 소비가 멈췄으면 DLT 토픽부터 확인한다.
- 로그의 `EVENT_SENT_TO_DLT`에 원본 토픽, partition, offset, 원인이 남는다.

## 처리 순서

1. 로그와 DLT 헤더의 예외 메시지로 원인을 확인한다. 형식 오류·계약 위반이면 보낸 쪽을 고쳐야 한다. 소비자는 모르는 `eventType`과 필드를 건너뛰므로, DLT에 온 메시지는 소비자가 쓰는 필드가 없거나 잘못된 경우다.
2. 원인을 고친 뒤 한 건이면 DLT 메시지를 키와 본문 그대로 원본 토픽에 다시 보낸다. 여러 건이면 위 소비자 그룹의 offset을 되감는다.
3. 대상이 없어 버리는 메시지는 원본 토픽·partition·offset과 판단 근거를 이슈에 남긴다.

다시 보낼 때 소비자별로 확인할 점:

- Core 환불 결과, Payment 환불 요청: 다시 보내도 안전하다. Core는 이미 확정한 환불 결과를 바꾸지 않으므로 재고와 쿠폰이 두 번 되돌아가지 않는다. Payment는 같은 환불 요청 ID를 한 번만 접수한다.
- Notification: 다시 보내도 안전하다. 알림은 이벤트 ID로 한 번만 저장한다. 오래된 메시지면 회원이 늦은 알림을 받는다.
- Catalog 가격·재고: 이벤트의 값을 그대로 덮어쓴다. 그 뒤에 더 새 값이 반영됐다면 오래된 메시지를 다시 보내지 않는다. Core의 현재 가격·재고와 비교한 뒤 보낸다.
