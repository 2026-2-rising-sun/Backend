# 2026-11-27 방송 비즈니스 지표 기록

## Live 시청 분·상호작용·결제 귀속과 Core 결제 묶음 이벤트 선택 필드

- 변경·판단: Live에 V10 분석 테이블 4개(`viewer_watch_minute`, `broadcast_interaction`, `broadcast_attributed_order`, `broadcast_promotion_coupon_use`)와 `POST /v1/broadcasts/{id}/interactions`(인증 선택, 202)를 추가했다. heartbeat 집계 성공 뒤 시청 분을, 쿠폰 새 발급(201) 뒤 PROMOTION_CLAIM을 남기며 이 두 기록의 실패는 응답을 바꾸지 않고 `shoppinglive.live.analytics.write.failures{kind}`만 올린다. `commerce.payment-group.v1`의 PaymentSucceeded를 consumer group `live-payment-attribution-v1`로 읽어 24시간 last-click 주문 귀속과 프로모션 쿠폰 사용을 저장한다. Core `PaymentGroupEventPublisher`는 모든 결제 묶음 이벤트에 `orders[].productId`·`couponId`를 선택 필드로 싣는다(schemaVersion 1 유지). 프로모션 쿠폰 해석은 프론트 `promotionCouponId`와 같은 `attributes.couponPolicyId`를 쓴다. 기존 발급 결과(200)는 새 발급이 아니므로 PROMOTION_CLAIM으로 세지 않았다. 이벤트 계약 검사기는 payload의 `couponId`를 집계 식별자로 오인하지 않도록 `groupNumber`를 먼저 보게 고쳤다. 설계: [Live 방송 분석 기록](../design-docs/services/live/overview.md#live-방송-분석-기록) · [Live ERD](../design-docs/services/live/erd.md) · [방송·알림 흐름](../design-docs/flows/live-notification.md).
- 검증: Java 21(Temurin), 격리 PostgreSQL 16 컨테이너(임의 포트, 작업 후 삭제).

| 명령 | 결과 |
|---|---|
| `./gradlew build --no-daemon --max-workers=2` | 성공. Live test 39·integrationTest 226, Core test 185·integrationTest 288(외부 Kafka 조건부 2 스킵), Notification integrationTest 106(PostgreSQL 조건부 3 스킵), 그 밖 모듈 실패 0. Live `test`는 같은 입력의 직전 실행 결과를 재사용(UP-TO-DATE) |
| `LIVE_PG_TEST=1 ./gradlew :services:live-service:migrationTest` | 10건 성공(V10 제약 검사 포함) |
| `./gradlew :services:{catalog,commercecore,live,payment}-service:postgresTest` | 19·207·6·203건 성공, 스킵 0 |
| `check_events.py --samples` | 계약 9·예시 31·표본 43 통과 |
| `check_structure.py`, `.github/scripts/{api,ci}` 단위 테스트 | 통과(21·47건, Python 3.12 컨테이너) |
| `scripts/check-docs.sh`, `render-api-docs.sh --check`, `render_design_docs.py --check`, `git diff --check` | 통과 |

- 미실행·한계: Catalog `elasticsearchTest`(Nori ES 필요)와 Live `redisTest`는 실행하지 않았다(ES 미준비, Redis 검사는 선택되지 않음). 실제 Kafka 브로커 경로는 아래 E2E 항목에서 확인했다. 로컬 Python이 3.9라 `scripts/check.sh`(3.10 이상 필요)는 쓰지 못해 같은 선택 결과의 명령을 개별 실행했다. 커밋·푸시·PR은 하지 않았다.
- 다음 작업: Infra가 DLT 토픽 자동 생성에 의존하지 않는 환경이면 `commerce.payment-group.v1.live.dlt`를 만든다. Grafana SQL은 위 테이블·컬럼 이름을 사용한다.

## 실제 서비스 E2E와 방송 쿠폰 주소 설정

- 변경·판단: 2026-11-09 서비스 분리([#326](https://github.com/2026-2-rising-sun/Backend/pull/326))에서 `live.products.commerce-url`이 `commercecore-url`로 바뀌었는데 `PromotionCouponClient`는 옛 키를 읽어 local·dev에서 주소가 비었다. 그래서 COUPON_DROP 생성과 쿠폰 발급이 503이었다. 쿠폰 원본이 CommerceCore에 있으므로 별도 키를 되살리지 않고 클라이언트가 `live.products.commercecore-url`을 읽게 바꿨다. `PromotionHttpTest`의 주입 키와 [로컬 연결 안내](../../scripts/local/README.md)도 맞췄다.
- 검증: 격리 Compose(PostgreSQL·Redis·Kafka 4.0·가짜 토스, 작업 후 볼륨까지 삭제) 위에서 Member·CommerceCore·Payment·Live jar를 local 프로필로 띄워 확인했다.

| 확인 | 결과 |
|---|---|
| 방송 상품 상세 클릭 → 주문서 → 가짜 토스 승인 | Core PaymentSucceeded(`orders[].productId`·`couponId` 포함)가 Kafka를 거쳐 `broadcast_attributed_order` 1행(할인 후 금액) |
| 같은 PaymentSucceeded 재전송 | 귀속 행 수 그대로 1 |
| JSON이 아닌 메시지 | `commerce.payment-group.v1.live.dlt`로 이동, `EVENT_SENT_TO_DLT` 로그 |
| 쿠폰 이벤트 발급(201·200) → 쿠폰 적용 결제 | PROMOTION_CLAIM 1행(201만), `broadcast_promotion_coupon_use` 1행 |
| Frontend 개발 서버로 시청 화면 조작(비로그인 → 로그인) | 노출·닫기·클릭·발급·상세·바로 구매 13행과 시청 분이 같은 브라우저 ID로 기록. 로그인 뒤 시청 분에 회원 ID |
| Member 중지 중 토큰 heartbeat | 503 `SERVICE_UNAVAILABLE`, 토큰 없이 200 |
| `./gradlew :services:live-service:spotlessCheck :services:live-service:check`, `scripts/check-docs.sh` | 통과(PromotionHttpTest 6건 포함) |

- 미실행·한계: local 프로필은 `/actuator/prometheus`를 열지 않아 실패 카운터 값은 보지 않았다. 실제 토스 결제창과 kind 배포는 하지 않았다.
