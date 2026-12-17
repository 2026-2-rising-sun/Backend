# 행동 로그 서비스 간 흐름 (초안)

> 상태: 초안. 팀 합의는 M2(Backend#477)에서 한다(Backend#478, 태스크 L1). 추천값으로 먼저 구현했다(수집 API Backend PR #495, CDC Infra PR #112, 기록 함수 Frontend PR #98, #99). 합의에서 바뀌면 따라 고친다. 지표 계산 규칙(제외 계정, 귀속 시간, 한국 날짜)은 M1·M2 공통 정의를 따른다.

방문, 상품 상세 조회, 구매 클릭을 사람 단위로 남겨 운영자 Grafana의 퍼널·배너·문구 비교에 쓴다. 이 문서는 무엇을 어떤 항목으로 기록하는지 정해서, Frontend(L3·L4)와 Backend(L2)와 Infra(L5·L6)가 함께 시작할 수 있게 한다.

## 전달 경로

| 출발 | 도착 | 처리 |
|---|---|---|
| 화면 | Frontend 기록 함수 | 이벤트 ID를 만들고 메모리 큐에 넣는다. 화면 동작을 막지 않는다 |
| 기록 함수 | Catalog 수집 API | 묶어서 보낸다. 실패하면 다음 전송에 한 번 더 넣고, 그래도 실패하면 버린다 |
| 수집 API | Catalog `event_outbox` | 항목마다 검사하고, 통과한 것만 공통 봉투로 저장한다. 같은 이벤트 ID는 한 번만 저장된다. Catalog DB에는 아직 Outbox 테이블이 없어 L2에서 공통 모듈의 테이블을 추가한다 |
| `event_outbox` | Kafka `catalog.behavior.v1` | Debezium EventRouter(L5). 기존 커넥터는 `commercecore` DB와 Catalog 스냅샷 토픽 전용이라 Catalog DB용 커넥터·slot·publication·권한을 새로 준비한다. 본문은 봉투 JSON 그대로 |
| Kafka | ClickHouse `analytics.events_raw` | 기존 적재(I2)에 토픽만 추가한다. 중복은 뷰에서 `event_id`로 한 번만 센다 |

- 실시간이 아니라 배치 지표다. 화면 조작 뒤 5분 안에 raw에 보이면 된다(L6 완료 기준).
- 기존 상품 조회수 집계(`ProductViewCounter`, 시간별 합계)는 랭킹용이라 그대로 둔다. 행동 로그는 이를 대체하지 않는다.

## 이벤트 종류

| eventType | 언제 보내나 | 퍼널 단계 |
|---|---|---|
| `PAGE_VIEW` | 구매자 화면에 들어올 때마다. 같은 화면을 다시 그려도 경로가 바뀌지 않으면 보내지 않는다 | 방문 |
| `PRODUCT_DETAIL_VIEW` | 상품 상세 데이터를 받아 화면에 보였을 때. 없는 상품(404)은 보내지 않는다 | 상세 |
| `PURCHASE_CLICK` | 상품 상세에서 `바로 구매` 또는 `장바구니 담기`를 눌렀을 때. 장바구니 담기는 성공했을 때만 보낸다 | 구매 클릭 |
| `BANNER_IMPRESSION` | 홈 배너의 절반 이상이 보였을 때(아래 노출 규칙). 한 화면 방문 안에서 배너마다 한 번만 보낸다(Frontend가 지킨다) | 배너 지표 |
| `BANNER_CLICK` | 홈 배너를 눌렀을 때 | 배너 지표 |
| `COPY_IMPRESSION` | 상품 카드의 실험 혜택 문구가 절반 이상 1초 넘게 보였을 때. 한 화면 방문 안에서 (`experimentKey`, `productId`)마다 한 번만 보낸다(Frontend가 지킨다) | 문구 비교 |
| `COPY_CLICK` | 그 문구를 보여 준 상품 카드를 눌렀을 때 | 문구 비교 |

- 주문 완료는 행동 로그로 보내지 않는다. 이전 Core는 결제 성공 이벤트(`commerce.payment-group.v1`의 `PaymentSucceeded`)를 썼지만 재설계한 Core는 이 이벤트를 보내지 않아, 지금은 주문 완료를 집계할 이벤트가 없다. 완료 화면도 `CHECKOUT`이다.
- 판매자 화면(`/seller/*`)과 운영 화면은 기록하지 않는다.

## 공통 항목

Frontend가 보내는 항목이다.

| 항목 | 타입 | 필수 | 내용 |
|---|---|---|---|
| `eventId` | UUID 문자열 | ○ | Frontend가 `crypto.randomUUID()`로 만든다. 재전송해도 같은 값이라 중복 제거의 기준이다 |
| `eventType` | 문자열 | ○ | 위 표의 값 |
| `occurredAt` | ISO-8601 UTC | ○ | 사용자가 행동한 시각(브라우저 시계) |
| `visitorId` | UUID 문자열 | ○ | 브라우저마다 하나. `localStorage`에 두고 계속 쓴다. 로그인과 관계없다 |
| `sessionId` | UUID 문자열 | ○ | 방문 한 번. 30분 동안 아무 기록이 없으면 새로 만든다. `sessionStorage`가 아니라 `localStorage`에 마지막 기록 시각과 같이 둔다(탭이 여러 개여도 한 방문) |
| `screen` | 문자열 | ○ | 화면 이름. 아래 표 |
| 이벤트별 항목 | | | 아래 표 |

서버가 채우는 항목이다. Frontend가 보내도 무시한다.

| 항목 | 내용 |
|---|---|
| `memberId` | 요청의 접근 JWT가 유효하면 그 회원 ID. 헤더가 없으면 `null`(비회원). 본문 값을 믿지 않는다 |
| `receivedAt` | 수집 API가 받은 시각 |

### 화면 이름 (`screen`)

| 값 | 경로 |
|---|---|
| `HOME` | `/` |
| `PRODUCT_DETAIL` | `/products/:productId` |
| `CART` | `/cart` |
| `CHECKOUT` | `/checkout`, `/checkout/cart`, `/order-sheets/:orderNumber`, `/order-sheets/:orderNumber/payment-return` (`/order-sheets/:orderNumber`는 결제 완료와 결제 뒤 주문 상세도 보여 준다) |
| `COUPONS` | `/coupons` |
| `LIVE` | `/lives`, `/lives/:liveId` (방송 지표는 범위 밖이지만 방문에는 넣는다) |
| `OTHER` | 위에 없는 구매자 화면(로그인, 알림, 내 정보, `/orders/lookup`, 환불 상세 등) |

화면 이름은 라우터가 고른 경로 패턴으로 정한다. 주소 문자열을 패턴 순서로 맞추면 `/orders/lookup`이 예전 주문 상세 경로(`/orders/:orderNumber`)로 잘못 잡힌다. 전체 URL과 검색어(query string)는 보내지 않는다. 결제 복귀 주소처럼 토큰이 붙을 수 있기 때문이다.

### 이벤트별 항목

| eventType | 항목 | 필수 | 내용 |
|---|---|---|---|
| `PAGE_VIEW` | `referrerScreen` | | 직전 화면 이름. 처음 들어오면 없음 |
| `PRODUCT_DETAIL_VIEW` | `productId` | ○ | 상품 ID(숫자) |
| | `entry` | | 어디서 왔나: `HOME`, `LIVE`, `CART`, `DIRECT`, `OTHER`. 배너가 생기면 `BANNER` 추가 |
| `PURCHASE_CLICK` | `productId` | ○ | 상품 ID |
| | `action` | ○ | `BUY_NOW`(바로 구매) 또는 `ADD_TO_CART`(장바구니 담기). `바로 구매`는 링크라 비회원이 눌러도 기록되고 로그인 화면으로 간다. 이 클릭도 센다(같은 `visitorId`가 로그인하면 회원과 이어진다) |
| | `quantity` | ○ | 고른 수량(1 이상) |
| `BANNER_IMPRESSION`, `BANNER_CLICK` | `bannerId` | ○ | 배너 ID. 형식 `^[a-z0-9][a-z0-9-]{0,63}$`. 홈 배너는 `GET /v1/banners`의 `bannerId`, 기획전 카드는 기획전 ID를 문자열로 |
| | `slot` | ○ | 자리: `HOME_HERO`, `HOME_BRAND_TOP`, `HOME_BRAND_BOTTOM`, `HOME_EXHIBITION`. 앞의 셋은 `GET /v1/banners`의 `slot`과 같고, `HOME_EXHIBITION`은 Today's Brand 기획전 카드다 |
| | `position` | ○ | 자리 안에서 화면에 보인 순서(1~99, 1부터). 메인 배너는 슬라이드 순서, 기획전 카드는 카드 순서다. 기획전은 한 쪽에 2장이라 쪽 번호는 `ceil(position / 2)`로 구한다 |

| `COPY_IMPRESSION`, `COPY_CLICK` | `experimentKey` | ○ | 실험 키. 형식 `^[a-z0-9][a-z0-9-]{0,63}$`. `GET /v1/experiments/{experimentKey}/assignment`의 실험 키와 같다 |
| | `group` | ○ | 배정 API가 준 그룹: `A`(지금 문구) 또는 `B`(바꾼 문구) |
| | `copyId` | ○ | 실험 대상 문구 요소. 형식 `^[a-z0-9][a-z0-9-]{0,63}$`(예: `free-shipping`). 문구 내용은 보내지 않는다 |
| | `productId` | ○ | 그 문구를 보여 준 상품 카드의 상품 ID(양의 정수) |

- 배너 기록의 `screen`은 `HOME`만 받는다.
- 문구 기록의 `screen`은 정해진 화면 이름이면 무엇이든 받는다. 상품 카드는 여러 화면에 나온다.

## 수집 API (L2에서 계약 확정)

| 항목 | 추천 |
|---|---|
| 경로 | `POST /catalog/v1/behavior-events` |
| 인증 | 비회원도 허용(`security: []`). 지금 Catalog 보안 설정은 GET만 열어 두므로 이 POST를 허용 목록에 넣는다. `Authorization`이 있고 유효하면 `memberId`를 붙인다. 틀리거나 만료된 토큰은 다른 공개 API처럼 `401`이다 |
| 부하 | 토큰이 붙은 요청은 Member 접근 세션을 동기로 확인한다. 묶음 전송(방문자당 10초에 한 번 정도)이라 상품 조회 요청보다 적지만, L2에서 실제 호출 수를 확인한다 |
| 본문 | `{ "events": [ ... ] }`. 한 번에 최대 50건, 64KB |
| 검사 | 항목마다 한다. 필수 항목 누락, `eventId`·`visitorId`·`sessionId`가 UUID 형식이 아님, 모르는 `eventType`·`screen`, `productId`가 양의 정수가 아님, `quantity`가 1~99 밖, 배너 기록의 `screen`이 `HOME`이 아님, `bannerId` 형식이나 `slot`이 틀림, `position`이 1~99 밖, 문구 기록의 `experimentKey`나 `copyId` 형식이 틀림, `group`이 `A`나 `B`가 아님, `occurredAt`이 받은 시각보다 5분 넘게 미래이거나 24시간 넘게 과거면 그 항목만 버린다. 버린 항목 때문에 묶음 전체가 실패하면 안 된다 |
| 응답 | `202`, 다른 Catalog API처럼 `ApiResponse`로 감싼다: `{ "success": true, "data": { "accepted": n, "rejected": m }, "error": null }`. 본문 형식이 틀리거나 50건·64KB를 넘으면 `400`, JSON이 아닌 형식은 `415` |
| 중복 | 같은 요청 안의 같은 `eventId`는 하나만 남긴다. 이미 저장된 `eventId`는 `INSERT ... ON CONFLICT DO NOTHING`(유일 제약은 `event_id` 하나)으로 건너뛰고 `accepted`로 센다. 공통 `EventOutbox.append`(JPA 저장)를 그대로 쓰면 UNIQUE 위반으로 트랜잭션 전체가 실패해 같이 온 새 기록까지 잃는다 |
| 저장 | 회원 이름·이메일·연락처, IP, User-Agent는 저장하지 않는다 |

## Kafka 메시지

ClickHouse 적재(I2)는 다른 토픽과 같은 공통 봉투를 기대한다. 봉투가 다르면 DLQ로 간다.

| 봉투 항목 | 값 |
|---|---|
| 토픽 | `catalog.behavior.v1` |
| 키 | `visitorId` (같은 방문자의 기록이 한 파티션에 순서대로) |
| `eventId`, `eventType`, `occurredAt` | Frontend가 보낸 값 |
| `schemaVersion` | `1` |
| `source` | `catalog-service` |
| `aggregateId` | `visitorId` |
| `payload` | `visitorId`, `sessionId`, `memberId`, `screen`, `receivedAt`과 이벤트별 항목 |

```json
{
  "eventId": "7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21",
  "eventType": "PURCHASE_CLICK",
  "schemaVersion": 1,
  "source": "catalog-service",
  "aggregateId": "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c",
  "occurredAt": "2026-12-09T03:12:45.120Z",
  "payload": {
    "visitorId": "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c",
    "sessionId": "c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e",
    "memberId": "11111111-1111-4111-8111-111111111111",
    "screen": "PRODUCT_DETAIL",
    "receivedAt": "2026-12-09T03:12:47.004Z",
    "productId": 501,
    "action": "BUY_NOW",
    "quantity": 1
  }
}
```

합의 뒤 L2가 이 내용으로 `contracts/events/`와 `contracts/api/catalog-service.yaml`을 만든다. L5는 토픽을 Infra `local/init/kafka/topics.tsv`와 k8s Kafka 설정에 추가하고(자동 생성에 맡기지 않는다), ClickHouse `topics.txt`에도 넣는다.

## Frontend 기록 함수 (L3)

| 항목 | 추천 |
|---|---|
| 호출 | `track(eventType, screen, properties)` 하나. 배너(B3)·문구(R4)도 같은 함수를 쓴다 |
| 전송 | 10초마다 또는 20건이 모이면 보낸다. 한 요청은 최대 20건이다. 화면을 숨기거나 닫을 때(`visibilitychange`가 hidden, `pagehide`) 남은 것을 보낸다 |
| 닫을 때 | `fetch(..., { keepalive: true })`. `sendBeacon`은 `Authorization` 헤더를 못 붙여 회원 기록이 비회원이 된다. `keepalive` 요청은 동시에 보내는 본문 합계가 64KB로 제한되므로 닫을 때는 가장 최근 20건짜리 요청 하나만 보내고 나머지는 버린다 |
| 실패 | 다음 전송 때 한 번 더 보내고, 그래도 실패하면 버린다. 큐는 최대 100건이고 넘치면 오래된 것부터 버린다. 예외를 화면으로 올리지 않는다 |
| 인증 실패 | `401`이면 같은 묶음을 `Authorization` 없이 한 번 다시 보낸다(비회원 기록이 된다). 기록 요청의 실패가 세션을 지우거나 로그인 화면으로 보내면 안 되므로 공통 HTTP 클라이언트의 `unauthorized` 처리를 타지 않게 한다 |
| 끄기 | 환경 변수로 끌 수 있게 한다. Playwright 회귀는 기본으로 끄고, L6 도착 확인만 켠다 |

## 배너·문구 노출로 늘리는 방법

새 화면 요소는 `eventType`을 추가하고 이벤트별 항목만 정한다. 공통 항목과 토픽은 그대로다.

| 추가할 eventType | 이벤트별 항목 | 쓰는 곳 |
|---|---|---|
| `BANNER_IMPRESSION`, `BANNER_CLICK` | 위 이벤트별 항목 표 | B3. 수집 API에 반영했다(Backend#479) |
| `COPY_IMPRESSION`, `COPY_CLICK` | 위 이벤트별 항목 표 | R4. 수집 API에 반영했다(Backend#483). 배정 규칙은 [ADR 0482](../../adr/0482-copy-ab-assignment.md), 배정 API는 `GET /v1/experiments/{experimentKey}/assignment`. 지표는 Grafana(Infra#93) |

첫 문구 실험은 다음과 같다.

| 실험 키 | `copyId` | A(지금 문구) | B(바꾼 문구) |
|---|---|---|---|
| `benefit-label-v1` | `free-shipping` | 무료배송 | 배송비 0원 |

- 노출은 요소의 절반 이상이 1초 넘게 보였을 때, 한 화면 방문(`PAGE_VIEW` 하나) 안에서 요소마다 한 번만 보낸다.
- 새 `eventType`을 추가하는 것은 호환 변경이다. 적재와 기존 뷰는 모르는 종류를 무시한다. 기존 항목의 뜻이나 타입을 바꿀 때만 `schemaVersion`을 올린다.
- 수집 API는 모르는 `eventType`을 버리므로, 새 종류는 Backend에 먼저 반영한 뒤 Frontend가 보낸다.

## 지표에서 쓰는 법 (F1 참고)

| 질문 | 기준 |
|---|---|
| 사람 | `visitorId`. 같은 방문자가 로그인한 기록이 있으면 그 `memberId`와 잇는다 |
| 주문과 연결 | 구매는 로그인해야 하므로 `PaymentSucceeded.memberId`와 `orders[].productId`로 `PURCHASE_CLICK`을 잇는다. 귀속 시간은 공통 정의(24시간 추천). `orders[].productId`는 Backend#485(PR #486)에서 추가하는 필드라 그 PR이 먼저 병합되어야 한다. 그 전 결제는 회원 단위로만 잇는다 |
| 제외 계정 | `memberId`가 `analytics.excluded_members`에 있으면 그 방문자의 기록 전체를 뺀다 |
| 날짜 | `occurredAt`을 한국 날짜로 |
| 늦게 온 기록 | 24시간 안의 늦은 도착은 받는다. 오늘과 어제는 "집계 중"으로 표시(공통 정의) |

## 열린 결정

1. 저장: 별도 행동 로그 테이블 없이 Catalog `event_outbox`에만 저장한다(추천). 원본 보관과 조회는 ClickHouse raw가 맡는다. 행을 지우면 UNIQUE로 막는 중복 제거 기간도 줄어들므로 최소 24시간(추천 7일)은 보관한다. CDC는 `published_at`을 채우지 않아 "발행된 행만 삭제"를 쓸 수 없다. 삭제 방법은 L5에서 커넥터 위치(LSN) 확인과 함께 정한다.
2. 전달: CDC(L5, EventRouter)로 할지, 공통 `OutboxRelay`로 할지. 기록 양이 결제 이벤트보다 훨씬 많아 CDC를 추천한다. CDC로 하면 Catalog의 relay가 같은 행을 또 보내지 않게 `shoppinglive.outbox.relay.excluded-topics`에 이 토픽을 넣는다. 어느 쪽이든 Kafka 본문은 위 봉투다.
3. `PURCHASE_CLICK`에 장바구니 화면의 `주문하기`(`/checkout/cart`)를 넣을지. 추천은 넣지 않음: 상품 상세 기준 퍼널을 단순하게 둔다.
4. `sessionId` 30분 기준과 `visitorId` 보관 기간(브라우저가 지우기 전까지).
5. 비회원 방문을 퍼널 1단계(방문)에 넣을지. 추천은 넣음: 방문율은 비회원을 포함해야 의미가 있다.
