# 새 결제 PG 라우팅과 수동 차단 (#454)

결제 생성과 결제창 열기(checkout)가 PG를 고르게 했다. 우선순위(TOSS → MOCK_2)에서 설정이 있고 서킷이 CLOSED이며 새 결제 차단 플래그가 꺼진 첫 PG다. 고를 PG가 없으면 결제 행을 바꾸지 않고 503 `PG_UNAVAILABLE`이다. 운영자는 내부 API로 PG별 차단 플래그를 켜고 끈다. 요구사항은 [결제 요구사항](../design-docs/services/payment/requirements/payment.md)의 `PAY-ROUTE-01·02·04·05·06`, 결정은 [ADR 0337-6](../adr/0337-6-pg-circuit-breaker-routing.md)이다.

## 변경

| 대상 | 내용 |
|---|---|
| `PgRouter` | `pick()`은 `payment.pg.routing.order` 순서로 `PgClients.isConfigured`(MOCK_2는 설정이 있을 때만), 차단 플래그 꺼짐, 서킷 CLOSED를 모두 만족하는 첫 PG다. HALF_OPEN·OPEN·FORCED_OPEN은 고르지 않는다. 차단 플래그는 캐시 없이 고를 때마다 DB에서 읽는다 |
| V7 `pg_routing_block` | PG당 1행(`pg_provider` PK, `blocked`, `updated_at`). 행이 없으면 꺼진 것이다. 켜기는 `INSERT … ON CONFLICT DO NOTHING` 뒤 값이 다를 때만 UPDATE라 멱등이고 변경 시각은 처음 켠 시각 그대로다 |
| 차단 API | `GET /v1/internal/pg-routing-blocks`, `PUT`·`DELETE …/{pgProvider}`. `X-Service-Token`(commercecore 권한), 모르는 PG는 400 `INVALID_REQUEST`. 계약 YAML은 스펙 PR 초안 그대로다 |
| 결제 생성 | 새 orderRef만 PG를 고르고 `insertIfAbsent`에 넣는다. 같은 orderRef 재요청은 고르지 않는다 |
| 결제창 | 고른 PG가 있으면 회차 증가 UPDATE 한 문장에서 `pg_provider = CASE WHEN <PG에 닿았을 수 있는 CONFIRM 기록> THEN pg_provider ELSE :pg END`. 없으면 다시 고를 수 없는 결제만 회차를 올리고, 0행이면 다시 읽어 CREATED·만료 전일 때만 503이다 |
| 승인 시작 | APPROVING으로 바꾼 트랜잭션에서 결제를 다시 읽은 PG를 `Attempt.pgProvider`에 담고, CONFIRM과 재시도는 그 PG로만 보낸다. 전에는 호출 때마다 결제를 다시 읽었다 |

재선택 판정(`PaymentRepository.CONFIRM_MAY_HAVE_LANDED`)은 `PgCallRepository.cancelMayHaveLanded`와 같은 기준이다. CONFIRM 행 중 SUCCESS·UNKNOWN, 또는 NOT_SENT이면서 `http_status`가 있는 행이 하나라도 있으면 저장된 PG를 유지한다. 기록 없음, NOT_SENT·응답 없음, DECLINED만 있으면 다시 고른다.

## 검증

로컬 macOS, JDK 21, 테스트 전용 PostgreSQL 16 컨테이너(`PAYMENT_TEST_POSTGRES_URL`)에서 실행했다.

| 명령 | 결과 |
|---|---|
| Red 커밋에서 새 테스트 실행 | 단위 8, H2 5, PostgreSQL 36건이 모두 단언 실패(컴파일 오류·예외 0). 현재 동작을 지키는 회귀 테스트(판정표의 "유지" 행, 승인 먼저 경합, 401·400 등)는 Red에서도 통과 |
| `./gradlew :services:payment-service:test integrationTest postgresTest migrationTest` | 종료 0, 실패 0 |
| Green 커밋의 테스트 파일 diff(Red → Green) | 0줄 |
| 뮤테이션 5종 | 아래 표. 4종은 테스트가 실패했고, 동작이 같은 1종(같은 트랜잭션 안 분리)은 통과 |
| `scripts/check.sh --base origin/feat/#453-pg-circuit --external` | 종료 코드와 선택된 검사는 PR 본문 |

| 뮤테이션 | 결과 |
|---|---|
| PG 변경을 회차 증가와 별도 커밋 UPDATE로 분리 | `PgReselectConcurrencyPostgresTest` 재선택 먼저 5/5, 순서 없는 경합 20/20 실패(결제창 -1의 CONFIRM이 MOCK_2로 감) |
| 같은 트랜잭션에서 회차 증가 뒤 PG 변경 UPDATE를 따로 실행 | 통과. 첫 UPDATE가 행 잠금을 잡아 승인 시작이 끼어들 수 없으므로 동작이 같다 |
| 판정표 SUCCESS 행 뒤집기 | `SUCCESS → TOSS` 1건 실패 |
| 판정표 NOT_SENT·응답 있음 조건 제거 | 401 관련 행 2건과 H2 차단 API 테스트 1건 실패 |
| 라우터가 OPEN만 제외 | HALF_OPEN·FORCED_OPEN 단위 3건, PostgreSQL HALF_OPEN 1건 실패 |

경합 테스트는 테스트가 결제 행을 `FOR UPDATE`로 잡고 두 요청이 행 잠금을 기다리는 것을 `pg_blocking_pids`로 확인한 뒤 놓는다. 먼저 기다린 쪽이 먼저 행을 얻으므로 "승인 먼저"와 "재선택 먼저"를 각각 정해 반복하고, 순서를 정하지 않은 경합도 20번 돌린다.

## 한계

- 서킷 상태는 파드마다 다르다. 같은 순간 두 파드가 다른 PG를 고를 수 있지만 결제마다 저장된 PG로만 이어서 호출하므로 돈의 흐름은 맞다.
- 차단 API는 commercecore 서비스 토큰을 쓴다. 운영자 전용 토큰·감사 메모는 두지 않았다.
- 같은 orderRef의 동시 생성 중 늦게 들어온 요청은 먼저 넣은 요청이 커밋되기 전에 PG를 고르므로, 그 순간 고를 PG가 없으면 503을 받을 수 있다. 재시도는 기존 결제로 200이다.

## 남은 일

- `PgFailoverScenarioPostgresTest`(#400 시나리오 PR).
- Frontend의 MOCK_2 결제창 분기(범위 밖).
