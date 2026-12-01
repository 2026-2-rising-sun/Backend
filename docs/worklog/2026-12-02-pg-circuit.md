# PG별 서킷 브레이커 (#453)

토스 호출이 PG별 서킷(`pgToss`, `pgMock2`)을 지나게 했다. 서킷이 막으면 요청을 보내지 않고 "보내지 않음"(NotSent)을 돌려준다. 결과 불명 조회기·고객 환불·시스템 보상은 마감 검사·선점 전에 서킷 허가를 받는다. 요구사항은 [결제 요구사항](../design-docs/services/payment/requirements/payment.md)의 `PAY-CB-01–07`, 정책 값과 이유는 [ADR 0337-6](../adr/0337-6-pg-circuit-breaker-routing.md)이다.

## 변경

| 대상 | 내용 |
|---|---|
| `build.gradle.kts` | `resilience4j-spring-boot3` 2.4.0. 애너테이션(`@CircuitBreaker`)은 쓰지 않는다 |
| `application.yml` | `resilience4j.circuitbreaker.configs.pg`와 `instances.pgToss`·`pgMock2`(`base-config: pg`), `record-result-predicate`, 헬스 인디케이터 끔, `payment.pg.health-probe`(3초·3초), 스케줄 풀 6 → 7 |
| `PgCircuit` | 레지스트리에서 꺼낸 서킷을 감싼다. `call`은 어댑터용, `runIfPermitted`는 스케줄러용이다. 먼저 받은 허가는 같은 스레드의 그 서킷 첫 호출이 쓰고, 호출 없이 끝나면 반납한다. 먼저 받은 허가로 나간 호출은 `RuntimeException`·`Error` 모두 실패로 기록한다. 상태 전이 로그(OPEN은 WARN) |
| `PgFailurePredicate` | 판정표: NotSent는 항상 실패, Unknown은 응답 없음·5xx·408·429만 실패 |
| `TossPaymentsClient` | 공통 `call()`이 서킷을 지난다. `CallNotPermittedException` → `NotSent("PG 서킷 열림")`. 시험 조회 `probe(deadline)`(`PgClient`에 추가). 서킷 없는 생성자 제거. 토스 빈은 `pgToss`, #452의 MOCK_2 빈은 `pgMock2` 서킷을 받는다 |
| `PgCircuits` | `pgToss`·`pgMock2` 서킷 빈을 `pg_provider`로 고른다. 클라이언트와 같은 `PgCircuit` 인스턴스라 먼저 받은 허가를 그 PG의 첫 호출이 쓴다 |
| `PgHealthProbe` | PG마다 HALF_OPEN일 때만 그 PG에 없는 결제 키로 조회. 404는 성공 |
| 조회기·고객 환불·시스템 보상 | 건마다 결제의 PG 서킷으로 `runIfPermitted`. 접수 직후 실행(`RefundIntakeService.execute`)도 같은 메서드를 지난다 |
| 스케줄러 묶음 조회 | 호출을 허용하는 PG(`PgCircuits.permittedProviders`, `PgCircuit.permitsCalls`)마다 `pg_provider` 조건과 기존 묶음 크기로 따로 조회한다. 막힌 PG(OPEN·FORCED_OPEN, HALF_OPEN 남은 허가 0)는 조회하지 않는다. 모르는 `pg_provider`(환불은 결제 없음 포함) 대상은 주기마다 1건 따로 집는다 |
| `PgCircuits.forPayment` | `pg_provider`를 해석할 수 없으면 늘 허가하는 서킷(DISABLED, 레지스트리 밖)을 돌려준다. 그런 결제는 #459의 PG 해석 실패 처리로 간다 |
| `PaymentOutcomeService.compensate` | 반환을 `Compensation`(CANCELED·ALREADY_APPROVED·DEFERRED)으로 바꿨다. 취소 대상이 저장 키이면 CANCELED 선점 전에 허가를 받고, 없으면 결제를 그대로 두고 DEFERRED. 대상 키가 다르면 기존대로 닫고 ERROR에 두 키(`paymentKey`, `storedPaymentKey`) |
| `ApprovalService` | 보상이 DEFERRED이면 202 처리 중(Pending). 결제는 APPROVING이고 정체 스위퍼 → 조회기가 다시 보상한다 |

호출부 5곳이 서킷에 막혔을 때:

| 호출부 | 막혔을 때 | 테스트 |
|---|---|---|
| 승인(`ApprovalService`) | 기존 NotSent 처리. CREATED로 되돌리고 `pg_order_id` NULL, `PgUnavailable`(503) | `PgCircuitCallSitesPostgresTest` |
| 승인·조회 뒤 보상 취소(`PaymentOutcomeService.compensate`) | 대상이 저장 키면 결제·`pg_call` 그대로, WARN, 승인 API 202, 다음 주기에 다시 보상. 대상 키가 다르면 CANCELED, CANCEL:NOT_SENT, 두 키 ERROR, 승인 API 409 | `PgCircuitCallSitesPostgresTest` |
| 결과 불명 조회기 | 허가가 없으면 그 건을 바꾸지 않는다 | `PgCircuitSchedulerSkipPostgresTest` |
| 고객 환불(접수 직후·재처리) | 같음 | `PgCircuitSchedulerSkipPostgresTest` |
| 시스템 보상(접수 직후·재처리) | 같음 | `PgCircuitSchedulerSkipPostgresTest` |

## 검증

로컬 macOS, JDK 21, 테스트 전용 PostgreSQL 16 컨테이너(`PAYMENT_TEST_POSTGRES_URL`)에서 실행했다.

| 명령 | 결과 |
|---|---|
| Red 커밋에서 새 테스트 실행 | 새 테스트가 모두 단언 실패(컴파일 오류 0). 기존 테스트 통과 |
| `./gradlew :services:payment-service:test integrationTest postgresTest` | 종료 0, 실패·스킵 0. 건수는 PR 본문 |
| Green 커밋의 테스트 파일 diff(Red 1 → Green 1, Red 2 → Green 2) | 둘 다 0줄 |
| 뮤테이션(판정 항상 false, 인스턴스 이름 오타 코드·yml, 스케줄러 허가 확인 제거, 결제 PG 무시, 먼저 받은 허가 무시·미반납, 보상 취소 허가 확인 제거, 안쪽 허가 재사용 제거) | 모두 해당 테스트가 실패했다(PR 본문 표) |
| `scripts/check.sh --base origin/feat/#452-pg-port --external` | PR 본문에 종료 코드와 선택된 검사 |

- Red/Green은 세 번이다. 1차는 서킷·판정·시험 조회·스케줄러 선허가, 2차는 스펙 리뷰에서 확정된 보상 취소 규칙, 3차는 #452 병합 뒤 결제의 PG별 서킷 선택이다. PG별 서킷 분리(양방향) 테스트는 병합 때 MOCK_2 클라이언트에 `pgMock2`를 넣어 3차 Red에서 이미 통과했다.
- 스펙(#458)이 Red 1 뒤에 확정되며 늘어난 문장은 테스트 보강 커밋으로 더했다(HALF_OPEN 허용 수 초과 차단, 지표 3종, 접수 직후 보상, 동시 실행 경합, 허가 수명). 구현을 바꾸지 않고 통과했고, 뮤테이션으로 실패를 확인했다.

## PR 리뷰 반영

| 지적 | 반영 | 테스트 |
|---|---|---|
| 스케줄러 3종이 PG 구분 없이 `LIMIT 50`을 집어, 토스 OPEN 중 토스 due가 50건 이상이면 MOCK_2 건이 토스 회복까지 밀린다 | PG별 조회와 막힌 PG 조회 생략. 모르는 PG 1건 별도 조회 | `PgCircuitBatchPostgresTest`(묶음 크기 2, 토스 2건 뒤 MOCK_2 1건), `PgCircuitTest`의 `permitsCalls` |
| 먼저 받은 허가로 나간 호출이 `Error`로 끝나면 기록되지 않아 HALF_OPEN 허가가 샌다 | `RuntimeException`과 `Error`를 모두 잡아 `onError`로 기록하고 다시 던진다 | `PgCircuitTest` |

- 새 테스트는 수정 전 커밋에서 단언 실패(컴파일 오류 0)였고, 수정 커밋의 테스트 diff는 0줄이다. 모르는 PG 대상 테스트는 처음에 기존 실패 로그를 회귀 방지로 확인했고, #459(65a2686b) 병합 뒤 그 행이 서킷에 막히지 않고 #459의 "PG를 정할 수 없는 시도" 처리(PG 호출 없음, 원인 값 ERROR)에 닿는지 보도록 병합 커밋에서 바꿨다.
- 인덱스는 추가하지 않았다. 테스트 PostgreSQL에서 결제 20만·환불 10만 행(토스 due 2만)으로 `EXPLAIN ANALYZE`를 보니 PG별 조회는 기존 부분 인덱스(`ix_payment_check`, `ix_refund_due`)와 `uq_payment_pg_provider_key`로 1–5ms, 모르는 PG 조회는 due 행 전체를 걸러 결제 6ms·환불 20ms였다.

## 한계

- 같은 실행의 두 번째 PG 호출(환불 `recover`의 조회 뒤 취소, 시스템 보상의 조회·취소)은 허가를 새로 받는다(PAY-CB-07). HALF_OPEN에서 막히면 그 호출은 NotSent로 기록되고 기존 재시도 규칙을 따른다.
- 시험 조회의 3초는 응답 데드라인이다. 소켓 읽기 타임아웃은 60초 그대로라 끊긴 가상 스레드가 잠시 남을 수 있다.
- 모르는 PG 대상은 주기마다 1건이다. 여러 건이면 처리 경로(#459)가 다음 시각을 미루는 동안 차례로 집힌다.
- 시스템 보상은 CREATED 결제처럼 PG를 부르지 않는 경우도 허가를 먼저 받으므로, 서킷이 열린 동안에는 다음 주기로 미뤄진다.
- 느린 호출로 열리는 경로와 HALF_OPEN 최대 대기(30초)는 시간이 필요해 동작 테스트 없이 설정 바인딩으로만 확인했다.

## 남은 일

- 이 PR만 머지된 동안 토스 장애 중 새 결제는 MOCK_2로 가지 못하고 503이다. #454(새 결제 라우팅)가 해소한다.
- `PgFailoverScenarioPostgresTest`(#400 시나리오 PR).
