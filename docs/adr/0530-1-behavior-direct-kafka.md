# ADR 0530-1: 행동 기록은 Analytics가 받아 Kafka로 바로 보낸다

결정 상태: 채택. [ADR 0478](0478-behavior-log-storage.md)의 저장·전달 방식을 대체한다.
구현 상태: #530. 수집은 Analytics [behavior](../../services/analytics-service/src/main/java/com/shoppinglive/analytics/behavior) 패키지가 맡고, 형식은 [수집 API](../../contracts/api/analytics-service.yaml)와 [행동 이벤트](../../contracts/events/analytics-behavior.yaml) 계약이 원본이다.

## 문제

행동 기록 수집이 상품을 맡은 Catalog에 들어 있었다. 판매자 지표 조회를 맡을 서비스를 따로 두면서 수집도 그 서비스로 옮기기로 했다. 그런데 그 서비스에는 DB가 없어 ADR 0478의 outbox와 CDC를 그대로 쓸 수 없다.

## 결정과 대안

- Analytics가 수집 API를 받아 `analytics.behavior.v1`로 바로 보낸다. 브로커가 저장을 확인하면 202, 3초 안에 확인하지 못하면 503으로 답한다.
- 화면은 실패한 기록을 정해진 횟수만큼 다시 보내고, 그래도 안 되면 버린다.
- 수집 단계에서는 중복을 거르지 않는다. ClickHouse 뷰가 `eventId`로 한 번만 센다.
- 대안: Analytics에 DB와 outbox를 두고 CDC로 보낸다(ADR 0478 방식). 행동 기록은 일부를 잃어도 주문·결제에 영향이 없다. 그 기록 때문에 테이블과 커넥터를 하나 더 두는 비용이 더 크다고 봤다.
- 대안: 수집을 Catalog에 그대로 둔다. 상품과 무관한 기록 때문에 Catalog에 outbox와 CDC 설정이 남는다.

## 영향

- Catalog의 `event_outbox`와 행동 로그 CDC 절차를 지웠다. 그래서 ADR 0478의 "outbox 행이 계속 쌓인다"는 한계도 없어졌다.
- Kafka가 받지 못한 기록은 잃는다([기술부채](../tech-debt.md)). 503으로 답한 기록이 뒤늦게 브로커에 들어가 두 번 쌓일 수 있지만 `eventId`로 걸러진다.
- 기록하는 행동의 범위와 `visitorId`·`sessionId` 규칙은 ADR 0478에서 정한 그대로다.
