# 2026-11-29 판매자 방송 통계

## 판매자 콘솔 통계 API와 Live V11

- 변경·판단

| 구분 | 내용 |
|---|---|
| DB | Live V11. 상호작용 유형 4개 추가, 귀속 주문 `quantity`·`payment_group_number`, `broadcast_window_order`, 조회 인덱스 4개. 제약 이름 `broadcast_interaction_type_check`는 PostgreSQL 16에 V1~V10을 적용해 확인했다. |
| 이벤트 | `commerce.payment-group.v1`의 `orders[].quantity` 선택 필드(없으면 1, schemaVersion 1 유지). |
| 소비 | PaymentSucceeded마다 귀속 행에 수량·결제 묶음을, 방송 중이던 연결 상품은 `broadcast_window_order`에 남긴다. |
| 수집 | BROADCAST_ENTER·SHARE·ALERT_SUBSCRIBE·ALERT_UNSUBSCRIBE. ALERT_*는 로그인 회원만. |
| API | `GET /v1/seller/analytics/broadcasts`, `.../broadcasts/{id}`, `.../insights`. 본인 범위는 Core 판매자 상품 목록. |
| 성능 | 시청 분을 브라우저 단위로 먼저 접고 `idx_watch_minute_viewer`를 추가했다(30일 방송 묶음 시청자 집계 790ms → 70ms). |

설계: [Live 판매자 방송 통계](../design-docs/services/live/overview.md#live-판매자-방송-통계) · [Live ERD](../design-docs/services/live/erd.md) · [API](../design-docs/services/live/api.md).

- 기준 확인: `feat/business-metrics`가 origin/dev `003305bb`(결제 재시도·보상 재설계 포함)로 fast-forward된 상태에서 Live·CommerceCore 전체 소스셋 컴파일이 통과했다. PaymentSucceeded는 `PaymentRelayService.approved` → `OrderPaymentResultApplier.finish(group, true)`에서 계속 발행된다. 이벤트 `occurredAt`은 결과 반영 시각이라 승인 반영이 늦어지면 Live의 결제 시각도 늦다.
- 검증: Java 21(Temurin), 격리 PostgreSQL 16·Redis 7 컨테이너(작업 후 삭제).

| 명령 | 결과 |
|---|---|
| `./gradlew :services:live-service:{test,integrationTest,spotlessCheck}` | test 39·integrationTest 229, 실패·스킵 0 |
| `LIVE_PG_TEST=1 ./gradlew :services:live-service:{migrationTest,postgresTest}` | 11·13건 성공, 스킵 0 |
| `LIVE_REDIS_TEST=1 ./gradlew :services:live-service:redisTest` | 12건 성공, 스킵 0 |
| `./gradlew :services:commercecore-service:{test,integrationTest,spotlessCheck}` | test 185·integrationTest 288(외부 Kafka 조건부 2 스킵) |
| `COMMERCECORE_TEST_POSTGRES_URL=... postgresTest --tests '*NotificationEventPostgresTest'` | 4건 성공 |
| 계약·문서 검사(Python 3.12 컨테이너) | `check_docs.py` 오류 0, API·설계 렌더 `--check` 불일치 0, `check_structure.py` 통과, `check_events.py --samples` 계약 9·예시 31·표본 45 통과, `.github/scripts/{api,ci}`·`scripts` 단위 테스트 21·47·51건 통과, `git diff --check` 통과 |

- 성능 측정: 임시 테스트로 실제 서비스 코드를 호출했다(측정 코드는 남기지 않음). 개발용 Mac의 PostgreSQL 16 컨테이너 기본 설정, 방송 200개(본인 50개, 45,000세션 방송 포함), 시청 분 1,086만·상호작용 316만·채팅 43만·귀속 4만·방송 시간 내 주문 5만 행.

| 조회 | 시간 |
|---|---|
| 목록(최근 종료 2건 지표 포함) | 0.74s |
| 45,000세션 방송 상세 | 0.18s |
| 분석 기본 30일(본인 방송 13개) | 1.54s |
| 분석 기본 30일 PRODUCT·WEEKDAY 묶음 | 0.68s·0.69s |
| 분석 4개월 전체(본인 방송 50개) | 첫 조회 2.86s, 재조회 1.43s |

- 미실행·한계: 실제 Kafka를 거친 새 필드·`broadcast_window_order` E2E와 Frontend 연동, kind 배포는 하지 않았다. CommerceCore의 다른 PostgreSQL 테스트와 Catalog·Payment·Member·Notification 검사는 실행하지 않았다. 삭제한 상품의 매출은 판매자 통계에서 빠진다. 커밋·푸시·PR은 하지 않았다.
- 다음 작업: 대량 적재 환경의 PostgreSQL은 적재 뒤 `VACUUM ANALYZE`가 필요하고, Docker 기본 `/dev/shm` 64MB에서는 병렬 VACUUM이 실패해 `shm_size`를 늘려야 한다.

## 리뷰 지적 4건 수정

| 지적 | 수정 |
|---|---|
| 예정·종료 화면의 상품 클릭이 깔때기를 100% 넘기고 시작 전 방송에 매출을 귀속할 수 있음 | PRODUCT_*는 LIVE에서만 저장. 그 밖의 상태는 검증 뒤 저장 없이 202 |
| 연결을 해제하면 기록된 매출이 사라짐 | 방송 상품을 현재 연결과 귀속·방송 시간 내 주문 상품의 합으로 판정(본인 방송·상세 상품 표·상품 묶음·필터) |
| 기본 기간이 다른 판매자 방송에 좌우됨 | 본인 방송의 최신 시작일 기준 |
| 극단 날짜가 500 | 연도 2000~2100, 기간 2년 이내를 벗어나면 400 |

- 이미 저장된 LIVE 밖 상품 클릭 행은 지우지 않는다. V11은 바꾸지 않았다.
- 검증: Java 21, 격리 PostgreSQL 16(작업 후 삭제).

| 명령 | 결과 |
|---|---|
| `./gradlew :services:live-service:{test,integrationTest,spotlessCheck}` | test 39·integrationTest 230, 실패·스킵 0 |
| `LIVE_PG_TEST=1 ./gradlew :services:live-service:{migrationTest,postgresTest} --rerun-tasks` | 11·16건 성공, 스킵 0 |
| 본인 방송 판정 SQL `EXPLAIN ANALYZE`(귀속 20만·방송 시간 내 50만 행) | 22ms |
| 문서·계약 검사(Python 3.12 컨테이너) | API·설계 렌더 `--check` 불일치 0, `check_docs.py` 오류 0, `check_structure.py`·`check_events.py`·`git diff --check` 통과 |

- 미실행: 실행 중인 데모 서비스는 이전 jar라 이 수정이 반영되지 않았고, 데모 데이터로 다시 확인하지 않았다. `redisTest`와 CommerceCore 테스트는 이번 수정 대상이 아니어서 다시 실행하지 않았다.

## 방송 소유자 추가

배경: `broadcast`에 소유자가 없어 남의 방송에 자기 상품을 연결한 판매자가 그 방송의 시청 지표를 볼 수 있었다. 위 기록의 "본인 상품이 연결된 방송" 기준과 "소유권을 구분하지 않는다"는 이 절로 대체한다.

| 구분 | 내용 |
|---|---|
| DB | `V12__broadcast_owner.sql`: `broadcast.seller_id` NULL 허용, `(seller_id, started_at DESC, id DESC)` 인덱스. backfill 없음 |
| 등록 | 등록 JWT의 회원이 소유자. 다른 판매자의 같은 Idempotency-Key는 409(동시 등록 경로 포함) |
| 관리 API | 방송별 12개 매핑을 소유자만. 남의 방송은 없는 방송과 같은 404. 프로모션 목록은 없는 방송도 빈 목록 대신 404 |
| 소유자 없는 방송 | 공동 관리 유지, 판매자 통계에서 제외 |
| 통계 | 본인 방송은 `seller_id` 기준. 매출·products는 본인 상품만, 상품이 없으면 0 |
| 판단 | 경로를 다시 해석하는 interceptor 대신 컨트롤러가 변환된 ID로 확인한다(`0x..` 같은 표기의 우회 방지). 새 매핑 누락은 테스트가 전체 매핑을 열거해 잡는다 |
| 테스트 수정 | 서비스 등록 호출에 소유자를 넣었다. 다른 판매자가 남의 방송을 수정하던 `BroadcastMetadataHttpTest`는 404 확인 뒤 소유자 없는 방송에서 기존 공동 관리 단정을 유지했다. 상품 연결 기준이던 통계 범위 단정은 소유자 기준으로 바꿨다 |

- 검증: Java 21, origin/dev `c8e3b01a` 기준, 격리 PostgreSQL 16·Redis 7(작업 후 삭제).

| 명령 | 결과 |
|---|---|
| `./gradlew :services:live-service:{test,integrationTest,spotlessCheck}` | test 40·integrationTest 238, 실패·스킵 0 |
| `LIVE_PG_TEST=1 ./gradlew :services:live-service:{migrationTest,postgresTest} --rerun-tasks` | 12·18건 성공, 스킵 0 |
| `LIVE_REDIS_TEST=1 ./gradlew :services:live-service:redisTest` | 12건 성공, 스킵 0 |
| 문서·계약 검사(Python 3.12 컨테이너) | API·설계 렌더 `--check` 불일치 0, `check_docs.py` 오류 0, `check_structure.py`·`check_events.py`·API 단위 테스트·`git diff --check` 통과 |

- 남은 한계: 기존 방송과 기존 데모 데이터는 `seller_id`가 비어 판매자 통계에 나오지 않는다. 데모 적재기가 소유자를 넣어야 한다. 상품 연결 때 상품 소유를 검사하지 않아, 남의 상품을 연결한 방송에서 난 그 상품 매출은 누구의 통계에도 보이지 않고 상품 주인의 방송 귀속에서도 빠진다. 데모 스택 재시작·실행 중 서비스·Frontend 확인은 하지 않았다.
