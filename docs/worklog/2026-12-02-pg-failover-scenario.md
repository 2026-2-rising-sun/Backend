# PG 장애 대응 시나리오 테스트 (#400)

#452·#453·#454를 합친 브랜치(`feat/#454-pg-routing`)에서 토스 장애 → MOCK_2 전환 → 회복을 실제 Spring 컨텍스트로 한 번에 돌리는 `PgFailoverScenarioPostgresTest`를 추가했다. 프로덕션 코드는 바꾸지 않았다. 요구사항은 [결제 요구사항](../design-docs/services/payment/requirements/payment.md)의 `PAY-CB-02·03·04·07`, `PAY-ROUTE-01~03·05·06`, [원장 요구사항](../design-docs/services/payment/requirements/ledger.md)의 `LED-06`이고, 결정은 [ADR 0337-6](../adr/0337-6-pg-circuit-breaker-routing.md)이다.

## 구성

| 항목 | 내용 |
|---|---|
| PG | 토스·MOCK_2 자리에 인프로세스 WireMock 2개(`org.wiremock:wiremock-standalone:3.13.2`, live-service와 같은 버전을 payment-service 테스트 의존성으로 추가). JDK HttpClient의 h2c 업그레이드를 받지 않게 평문 HTTP/2를 끈다 |
| 빈 | 운영 빈 배선 그대로(실제 `CircuitBreakerRegistry`, 토스·MOCK_2 클라이언트, 라우터, 조회기, 환불 재처리, 시험 조회 스케줄러). 재처리 주기만 세려고 `UserRefundExecutor`를 spy로 감싼다 |
| 설정 | 창 20·최소 10건·실패율 50%는 운영 값. OPEN 대기·HALF_OPEN 최대 대기 10초, 조회기·재처리·시험 조회 주기 100ms로 시간 값만 줄였다. 정체 정리·만료는 1시간으로 사실상 끈다 |
| 대기 | `Thread.sleep` 없이 Awaitility 기한 폴링으로 OPEN·CLOSED·환불 완료를 기다린다 |
| 호출 수 | WireMock 요청 기록을 URL(`/v1/payments/confirm`, `/v1/payments/{key}/cancel`)별로 센다. 시험 조회·결과 불명 조회(GET)는 세지 않는다 |
| 격리 | 클래스 전용 스키마, `@DirtiesContext`로 클래스가 끝나면 스케줄러가 도는 컨텍스트를 버린다. 테스트 전후로 DB의 스케줄러 대상(UNKNOWN 결제 `next_check_at`, PROCESSING·UNKNOWN 환불 `next_attempt_at`)을 비우고, 서킷이 CLOSED가 아니면 `transitionToClosedState()`를 거친 뒤 `reset()`한다. resilience4j 2.4.0의 `reset()`은 OPEN·HALF_OPEN 자동 전이 예약을 취소하지 않아, 앞 테스트의 대기 타이머가 다음 테스트에서 전이를 일으키기 때문이다 |

## 시나리오

| 단계 | 확인 |
|---|---|
| 1 | P1 생성·승인 응답과 DB `pg_provider`가 TOSS, 승인 분개 PG_CUSTODY 줄도 TOSS |
| 2 | 토스 전체 503에서 승인 5건이 결과 불명(202). P1 성공 1 + 실패 9건으로 최소 호출 수를 채워 OPEN. 이후 토스 confirm·cancel 0건 |
| 3 | 장애 전에 토스로 정한 P2의 승인은 503 `PG_UNAVAILABLE`, 조회는 CREATED·`pgOrderId` 없음. 결제창 재오픈은 `pgProvider=MOCK_2`(`-2` 회차), 승인은 MOCK_2 confirm 1건, PG_CUSTODY는 MOCK_2 |
| 4 | P1 환불(4000원) 접수 직후 실행과, 재처리 대상으로 만든 뒤 재처리 주기 2번 이상 모두 건너뛴다. 환불 행(`attempt_count` 0·일정) 그대로, 토스·MOCK_2 cancel 0건, 서킷은 계속 OPEN이고 전이는 CLOSED→OPEN 1번 |
| 5 | 장애를 지우면 OPEN→HALF_OPEN→CLOSED(시험 조회 경로 호출 확인). P1 환불은 토스 cancel 1건으로 SUCCEEDED, MOCK_2 cancel 0건. 새 결제 P3는 토스 |
| 마감 | 장애 중 조회 마감이 지난 결과 불명 결제는 회복 뒤 토스 조회 1번(IN_PROGRESS 반영) 뒤 `next_check_at`이 비어 멈춘다 |

추가 테스트 2개: 토스 서킷 OPEN + MOCK_2 차단 플래그면 결제 생성·다시 고를 결제창이 503이고 결제·판매자 금액 행과 결제창 열(`checkout_seq`·`pg_order_id`·`pg_provider`·`updated_at`)이 그대로다. 토스 차단 플래그를 켜면 서킷이 CLOSED여도 새 결제는 MOCK_2이고, 이미 토스로 승인한 결제의 환불은 토스 cancel 1건·MOCK_2 0건이다.

## 검증

로컬 macOS, JDK 21, 테스트 전용 PostgreSQL 16 컨테이너(`PAYMENT_TEST_POSTGRES_URL`)에서 실행했다.

| 명령 | 결과 |
|---|---|
| `./gradlew :services:payment-service:postgresTest --tests '*PgFailoverScenarioPostgresTest' --rerun` 20회 연속(리뷰 반영 뒤) | 20/20 종료 0, 매회 3건 실행·실패 0·스킵 0. 1~10회는 부하 없이 17~18초, 11~20회는 `--max-workers=2`와 `yes` 6개(8코어)로 CPU 부하를 준 상태에서 23~28초 |
| 프로덕션 코드 diff(`git diff origin/feat/#454-pg-routing --stat -- '*/src/main/*'`) | 0줄 |
| 뮤테이션 5종(커밋하지 않고 되돌림, 리뷰 반영 뒤 다시 실행) | 아래 표. 5종 모두 단언 실패 |
| `scripts/check.sh --base origin/feat/#454-pg-routing --external` | 종료 코드와 선택된 검사는 PR 본문 |

| 뮤테이션 | 실패한 단언 |
|---|---|
| 라우터가 OPEN인 PG도 고름 | 3단계 결제창 `pgProvider` MOCK_2 기대에 TOSS, 고를 PG 없음 테스트의 생성 503 기대에 201 |
| 스케줄러·최초 실행의 서킷 선허가 생략 | 4단계 환불 행 `attempt_count` 0 기대에 1 |
| HALF_OPEN 시험 조회 안 함 | 5단계 CLOSED 대기 시간 초과 |
| 조회 마감이 지난 결제를 마지막 조회 없이 멈춤 | 마감 결제의 토스 조회 1건 기대에 0건 |
| 환불을 결제 PG가 아닌 MOCK_2로 보냄 | 5단계 환불 완료 대기 시간 초과, 수동 차단 테스트 환불 SUCCEEDED 대기 시간 초과 |

## 리뷰 반영

- 서킷 `reset()`이 자동 전이 예약을 취소하지 않는 누수: 테스트 전후 정리(위 격리 항목)로 막았다.
- 수동 차단 테스트의 100ms 재처리 스케줄러 경합: 취소 응답을 환불 접수 전에 걸고, SUCCEEDED를 기한 있는 폴링으로 기다린 뒤 호출 수·서킷 상태를 본다.
- OPEN 대기 벽시계 의존: 대기를 10초로 늘리고, 장애 스텁을 지운 직후에도 OPEN·전이 1번을 단언한다.
- 이 PR은 `Refs #400`이다. #400은 배포 순서(Payment → Core)상 마지막인 #461에서 닫는다.

## 한계

- 2~4단계(로컬 약 1초)가 OPEN 대기(10초) 안에 끝나야 한다. 늦으면 HALF_OPEN에서 환불이 토스로 나갈 수 있어, 4단계 끝과 장애 스텁을 지운 직후에 서킷이 OPEN이고 전이가 CLOSED→OPEN 1번뿐인지 단언해 거짓 통과 대신 실패로 드러나게 했다.
- 장애로 결과 불명이 된 나머지 결제 4건은 시나리오 동안 조회를 1시간 뒤로 미룬다. 대기가 10초라 회복 시점에 첫 조회(10초)가 겹치면 그 조회가 HALF_OPEN 허용 수 5개를 채워 시험 조회 없이 CLOSED가 될 수 있다. 운영에서도 일어나는 정상 동작이지만, 이 테스트는 시험 조회 경로(PAY-CB-04)를 확인하려고 뺐다.
- Frontend의 MOCK_2 결제창 분기와 Infra#72(로컬 MOCK_2)는 이 테스트 밖이다.
