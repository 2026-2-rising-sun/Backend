# ADR 0530-2: 지표는 ClickHouse가 Kafka를 읽어 계산하고 Analytics는 조회만 한다

결정 상태: 채택
구현 상태: #530. 조회는 Analytics [seller](../../services/analytics-service/src/main/java/com/shoppinglive/analytics/seller) 패키지, 적재와 뷰는 Infra `analytics/clickhouse/`(Infra PR #129)에 있다.

## 문제

판매자에게 매출, 판매 순위, 쿠폰 성과를 보여 줄 API가 필요하다. 운영자도 Grafana에서 같은 숫자를 본다. 지표를 어디서 계산할지, 주문 이벤트에 없는 카테고리를 어떻게 붙일지 정해야 했다.

## 결정과 대안

- ClickHouse가 Kafka 토픽을 직접 읽어 원본을 쌓고, 중복 제거·한국 날짜·순매출 계산은 뷰에 둔다. Analytics는 읽기 전용 계정으로 판매자 뷰의 기간 합계만 조회하고, Grafana도 같은 뷰를 읽는다.
  - 대안: Analytics가 이벤트를 소비해 자기 DB에 집계한다. 계산이 Grafana용과 API용 두 곳에 생겨 숫자가 어긋날 수 있다.
- 판매자 ID는 토큰에서만 읽어 조회 조건으로 넣는다. 요청 값으로 받지 않는다.
- 카테고리는 이벤트에 싣지 않는다. ClickHouse 딕셔너리가 Catalog 내부 API(`GET /v1/internal/product-categories`)를 5분마다 읽어 붙인다.
  - 대안: 주문 이벤트에 카테고리를 싣는다. 주문을 만드는 Core가 가진 정보가 아니어서 Core가 Catalog에서 받아 실어야 한다.
  - 대안: Catalog가 상품 이벤트를 보낸다. 분류 하나 때문에 토픽과 생산자가 늘어난다.

## 영향

- 지표 정의를 바꾸려면 Infra의 `views.sql`을 고친다. Backend 계약은 응답 형식만 정한다.
- ClickHouse가 없거나 5초 안에 답하지 않으면 판매자 지표 API는 503이다. 수집 API는 영향을 받지 않는다.
- 카테고리를 쓰는 뷰를 따로 두었다. Catalog가 꺼져 있어도 매출 조회는 된다.
- 카테고리는 조회하는 시점의 분류로 붙는다. 분류를 바꾸면 과거 매출도 새 분류로 보인다.
