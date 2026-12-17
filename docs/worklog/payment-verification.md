# Payment 실행 검증 요약

Payment 요구사항([결제](../design-docs/services/payment/requirements/payment.md), [원장](../design-docs/services/payment/requirements/ledger.md), [환불](../design-docs/services/payment/requirements/refund.md))의 완료 근거로, 무엇을 어떤 명령과 환경에서 확인했고 무엇을 확인하지 않았는지만 모았다. 동작 설명은 [Payment 개요](../design-docs/services/payment/overview.md)에 있다.

원문 워크로그(2026-11-13 Payment 절, 2026-11-17 계약 호환, 2026-11-23, 2026-12-02 PG 장애 대응)와 #337 실행 계획은 커밋 `916bf3f9` 이전 git 이력에 있다. 수치는 각 시점의 마지막 실행 값이고, PR 본문에만 있다고 적힌 값은 옮기지 않았다.

## 결제 생성·승인·원장

이슈 [#347](https://github.com/2026-2-rising-sun/Backend/issues/347), [#348](https://github.com/2026-2-rising-sun/Backend/issues/348), [#338](https://github.com/2026-2-rising-sun/Backend/issues/338). PostgreSQL 검사는 모두 `--external`과 임시 PostgreSQL 16으로 실행했다.

| 이슈·PR | 명령 기준 | 결과 |
|---|---|---|
| #347 기존 Mock 삭제 | `check.sh --base origin/dev --external` | 실패 0. Core test 151, integrationTest 238(Kafka 조건부 스킵 2), postgresTest 24, Payment 전부 통과. 이벤트 표본 22건 수동 통과 |
| #348 V4 스키마(PR #354) | `check.sh --base <#347 브랜치> --external` | test 1, integrationTest 5, migrationTest 9, postgresTest 3, 스킵 0 |
| #348 생성·결제창·조회(PR #355) | 부모 브랜치 기준 `--external` | test 1, integrationTest 49, postgresTest 6(동시 생성·동시 결제창·판매자 번호 충돌 롤백), migrationTest 9, 스킵 0 |
| #338 원장(PR #356) | 부모 브랜치 기준 `--external` | test 10, integrationTest 57, postgresTest 9(같은 사건 순차·8스레드 동시 중복·롤백), 스킵 0 |
| #338 토스 클라이언트(PR #353) | `check.sh --base origin/dev` | 통과, 토스 테스트 36건 포함. postgresTest는 DB를 쓰지 않아 실행하지 않음 |
| #338 승인 처리(PR #357) | 부모 브랜치 기준 `--external` | test 46, integrationTest 63, postgresTest 23(동시 승인 8건, 승인 반영 8스레드 경합, outbox 실패 롤백, 보상 취소 실패), 스킵 0. 전체 결과는 무관한 Core Kafka 2건·notification 3건 스킵으로 incomplete, 이벤트 표본 27건 수동 통과 |
| #338 승인 API·8초 대기(PR #358) | 부모 브랜치 기준 `--external` | test 48, integrationTest 75, postgresTest 27, 스킵 0. 토스 지연 → 202 → 뒤에서 APPROVED·CREATED·UNKNOWN 반영, 대기 중 DB 연결 0 확인 |

종료 시나리오는 `PaymentScenarioPostgresTest`(토스는 `MockRestServiceServer`)가 생성 → 승인(APPROVED, 분개 1건, outbox 1행), 거절 → 다시 결제 → 승인, UNKNOWN → 조회 DONE과 분개별·전체 차변 합 = 대변 합을 확인한다.

실제 토스 테스트 키(#338, PR #366): 결제창 인증 → 승인 API 200 APPROVED. `tossSandboxTest`(`test_sk_` 키가 없으면 건너뜀, CI 제외)로 잘못된 키 401 → 보내지 않음, 없는 paymentKey 승인 404 `NOT_FOUND_PAYMENT_SESSION` → 거절, 조회 404 `NOT_FOUND_PAYMENT` → 거절을 확인했다. 로컬 payment-service와 가짜 토스로 성공·거절·거절 뒤 성공·12초 지연·5xx 뒤 조회 승인·금액 불일치 보상 취소·결제창 회차 변경을 수동 확인했다. local 기본값을 가짜 토스로 바꾼 뒤 승인 200, `local,toss-real`에서 실제 토스 404 → 422 DECLINED를 확인했다.

확인하지 않은 것: 데이터가 있는 옛 테이블 위의 V4 적용과 운영 DB, NOT NULL·부분 인덱스 개별 검사, 토스 멱등 키 재사용 응답, H2의 `ON CONFLICT` 형태, 연결 타임아웃 실측, 기본 8초 실측과 Tomcat 부하, DB 연결 대기로 검증 단계가 8초를 넘는 경우(Hikari 기본 30초).

## 결과 불명 복구·만료

이슈 [#349](https://github.com/2026-2-rising-sun/Backend/issues/349), PR #359. 부모 브랜치 기준 `check.sh --external`(임시 PostgreSQL 16)에서 test 50, integrationTest 75, postgresTest 53, 스킵 0. `--base origin/dev --external`은 무관한 Core Kafka 2건·notification 3건 스킵과 다른 서비스 postgresTest 미실행으로 incomplete였고, Payment test·integrationTest·postgresTest·migrationTest(9)와 이벤트 표본 수동 실행은 통과했다. 결제 1차 종료 표는 "#358 기준 실행"이라고 적었지만 가장 마지막 수치는 이 #359 실행이다.

첫 실행에서 Payment 단위 테스트 1건이 한 번 실패했고 6번 재실행에서 재현되지 않아 이름을 확인하지 못했다. 실제 토스 테스트 키 조회, 여러 인스턴스 배포, 스케줄러 부하는 확인하지 않았다.

## 환불·시스템 보상

이슈 [#384](https://github.com/2026-2-rising-sun/Backend/issues/384)(결과 계약), [#385](https://github.com/2026-2-rising-sun/Backend/issues/385)(요청 소비·결과 발행), [#370](https://github.com/2026-2-rising-sun/Backend/issues/370)(구매자 환불), [#386](https://github.com/2026-2-rising-sun/Backend/issues/386)(시스템 보상). 환경은 임시 PostgreSQL 17, #385는 EmbeddedKafka를 함께 썼고 #370은 가짜 토스를 썼다.

| 이슈 | 마지막 실행 결과 |
|---|---|
| #384 | `check.sh --base origin/dev`의 docs·api·events 통과, gradle build 성공(외부 테스트 스킵으로 incomplete), 표본 33개 통과, 상태별 규칙 음성 검사 8건 거부. postgresTest 미실행 |
| #385 | 리뷰 반영 뒤 test 77, integrationTest 75, postgresTest 87, migrationTest 9, 표본 43개. `check.sh --external`은 기존 Core·Notification 스킵으로 incomplete |
| #370 | 6차 리뷰 반영 뒤 test 80, integrationTest 75, postgresTest 127, migrationTest 9, 실패·스킵 0. 선점 번호 재사용으로 취소가 두 번 나가는 경로를 Red(호출 2회)로 재현한 뒤 막았다 |
| #386 | 6차 리뷰 반영 뒤 test 82, integrationTest 75, postgresTest 191, migrationTest 9. 선점 검사 6곳을 지우는 변이를 각각 새 테스트가 잡았다. `check.sh --external`은 incomplete(외부 테스트 스킵 5건), 표본 46개 직접 실행 통과 |

토스 sandbox 부분·전액 취소는 #378+#396 임시 통합 E2E에서 확인됐다(2026-11-21). #399(부분 환불 비차단)는 Core만 바꿨고 `KafkaRefundPostgresTest` 61/61 통과, Core postgresTest 204건 중 1건(#389 격리 문제, 단독 실행 통과) 실패였다.

확인하지 않은 것: #385·#370·#386 단독 Infra E2E(#385는 로컬 스택 중지·5432 충돌), #386의 실제 토스 호출, #399의 실제 토스 환불, 토스의 환불 진행 중 실제 응답(#401은 테스트로만 확인), 실제 토스의 5xx·타임아웃·부분 취소(가짜 토스로만 확인).

## PG 장애 대응(서킷·라우팅·MOCK_2)

이슈 [#400](https://github.com/2026-2-rising-sun/Backend/issues/400)과 하위 #452(PG 포트·MOCK_2), #453(서킷), #454(라우팅·차단 플래그). 결정은 [ADR 0337-6](../adr/0337-6-pg-circuit-breaker-routing.md). 로컬 macOS, JDK 21, 테스트 전용 PostgreSQL 16(`PAYMENT_TEST_POSTGRES_URL`).

- 스펙(PR #458): 문서·API 생성 검사와 `check.sh --base origin/dev` 종료 0(Gradle 테스트는 선택되지 않음).
- #452: Payment test 137, integrationTest 76, postgresTest 209, migrationTest 10, 실패·스킵 0. MOCK_2 설정 누락 검사 무력화, 401을 UNKNOWN으로 분류, 원장 PG를 TOSS로 바꿈, V6 환불 백필 무효화 변이가 모두 테스트에 잡혔다. 타임아웃 경계 3건은 Red에서 한도 초과 2건이 실패했다.
- #453: `test integrationTest postgresTest` 종료 0, 실패·스킵 0(건수는 PR 본문). Red/Green 3회, Green 커밋 테스트 diff 0줄. 판정·인스턴스 이름·스케줄러 허가·보상 취소 허가 등 뮤테이션이 모두 실패했다. 결제 20만·환불 10만 행 `EXPLAIN ANALYZE`에서 PG별 조회 1–5ms, 모르는 PG 조회 결제 6ms·환불 20ms.
- #454: Red에서 단위 8, H2 5, PostgreSQL 36건 단언 실패 후 `test integrationTest postgresTest migrationTest` 종료 0. 뮤테이션 5종 중 4종 실패, 같은 트랜잭션 안 분리 1종은 동작이 같아 통과. 재선택·승인 경합은 `pg_blocking_pids`로 잠금 대기를 확인하고 순서별 5회, 순서 없는 경합 20회 반복했다.
- 시나리오 `PgFailoverScenarioPostgresTest`(WireMock 2개를 토스·MOCK_2 자리에, 운영 빈 배선, 시간 값만 축소): `--rerun` 20회 연속 매회 3건 통과, 11~20회는 CPU 부하 상태. 토스 503 → OPEN → 새 결제 MOCK_2 → 환불 보류 → HALF_OPEN 시험 조회 → CLOSED → 환불 토스 cancel 1건을 확인했다. 프로덕션 코드 diff 0줄, 뮤테이션 5종 모두 실패.

확인하지 않은 것: 실제 외부 PG와 운영 환경, 느린 호출로 열리는 경로와 HALF_OPEN 최대 대기 30초(설정 바인딩만 확인), Frontend MOCK_2 결제창 분기, Infra#72 로컬 MOCK_2. 원문의 `check.sh --external` 종료 코드는 #452(스펙 병합 전 종료 0) 외에는 PR 본문에만 있다.

## 계약 호환

이슈 [#364](https://github.com/2026-2-rising-sun/Backend/issues/364), PR #365. Core의 결제 중계가 새 Payment 계약(팀원 브랜치 고정 커밋 `800b41fd`의 DTO·OpenAPI 2.0.0)과 맞는지 확인했다. OpenJDK 21에서 HTTP 클라이언트 계약 테스트 11건 실패·스킵 0. Core 요청을 직렬화해 팀원 DTO 3개로 역직렬화·검증했다. Core 단위 183건 실패·스킵 0, 통합 312건 중 스킵 2(외부 Kafka 미설정), 작업 전용 postgres:16에서 postgresTest 196건 실패·스킵 0, 이벤트 계약 8개·표본 23개 통과.

DTO 검증은 실제 Payment 컨트롤러·DB·PG를 띄운 증거가 아니고, 이벤트 표본 검사는 실제 브로커 전달 증거가 아니다.

## 확인하지 않은 것

- 운영 배포와 운영 DB 적용, 여러 실제 인스턴스 배포와 부하.
- 실제 토스 운영. 테스트 키로는 승인 200, 401, 404만 확인했고 5xx·타임아웃·부분 취소·환불 진행 중 응답은 가짜 토스나 테스트로만 확인했다.
- 실제 외부 2차 PG. MOCK_2는 WireMock으로만 돌렸다.
- 일부 PR 단독의 Infra 로컬 스택 E2E.
- DLT 유입·장기 미확정 알림의 실제 수신(Infra #64, #387).
- 테스트가 없는 공백: 정책0(legacy) 주문 환불 409, 옛 `payment_relay_refund` 행이 있을 때 늦은 승인 롤백, LED-REFUND-01의 구매확정 전후 분개 비교.
