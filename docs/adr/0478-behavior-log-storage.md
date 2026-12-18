# ADR 0478: 행동 로그는 Catalog outbox에 남기고 CDC로 보낸다

결정 상태: 채택. 별도 팀 합의 없이 아래 추천값으로 구현하고 #477·#478을 닫았다(2026-12-13).
구현 상태: 완료. 수집은 Catalog [behavior](../../services/catalog-service/src/main/java/com/shoppinglive/catalog/behavior) 패키지(#479, PR #495), 전달은 Infra CDC(Infra PR #112), 화면 기록 함수는 Frontend(PR #98, #99)에서 했다. 형식은 [수집 API](../../contracts/api/catalog-service.yaml)와 [행동 이벤트](../../contracts/events/catalog-behavior.yaml) 계약이 원본이다.

## 문제

방문, 상품 상세 조회, 구매 클릭, 배너·문구 노출을 사람 단위로 남겨 운영자 Grafana의 퍼널·배너·문구 비교에 쓰려 한다. 기록 양은 주문·결제 이벤트보다 훨씬 많고, 화면이 같은 기록을 다시 보낼 수 있다. 어디에 저장하고 어떻게 분석 저장소(ClickHouse)로 보낼지 정해야 했다.

## 결정

| 결정 | 이유 |
|---|---|
| 별도 행동 로그 테이블 없이 Catalog `event_outbox`에만 저장한다 | 원본 보관과 조회는 ClickHouse raw가 맡는다 |
| outbox 행은 지금 지우지 않는다 | `event_id` UNIQUE가 중복 제거 기준이라 행을 지우면 중복을 막는 기간도 줄어든다. CDC는 `published_at`을 채우지 않아 "발행된 행만 삭제"도 쓸 수 없다 |
| Kafka 전달은 공통 relay가 아니라 Debezium CDC(EventRouter)가 맡는다 | 기록 양이 결제 이벤트보다 훨씬 많다. relay는 `excluded-topics`로 이 토픽을 건너뛴다 |
| 비회원 방문도 기록하고 퍼널 1단계(방문)에 넣는다 | 방문율은 비회원을 포함해야 의미가 있다 |
| 장바구니 화면의 `주문하기`는 구매 클릭에 넣지 않는다 | 상품 상세 기준 퍼널을 단순하게 둔다 |
| 방문(`sessionId`)은 30분 동안 기록이 없으면 새로 만든다. `visitorId`는 브라우저가 지우기 전까지 쓴다 | 탭이 여러 개여도 한 방문으로 센다 |

합의 이슈에서 추천값만 정했고, 대안을 따로 비교하지는 않았다.

## 영향

- outbox 행이 계속 쌓인다. 삭제 주기는 CDC 커넥터 위치 확인과 함께 정한다([기술부채](../tech-debt.md)).
- CDC가 멈추면 대신 보내는 경로가 없다. 같은 이벤트가 중복 전달될 수 있으므로 소비자는 `eventId`로 한 번만 센다(계약에 적음).
- 재설계한 Core는 결제 성공 이벤트를 보내지 않아 지금은 구매 클릭을 실제 주문과 이어 보지 못한다.
- 지표 계산(제외 계정, 한국 날짜, 늦게 온 기록)은 Infra ClickHouse 뷰가 맡는다.
