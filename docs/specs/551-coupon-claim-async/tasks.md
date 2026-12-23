---
description: "쿠폰 발급 고도화 작업 목록"
---

# 작업 목록: 쿠폰 발급 고도화

**입력**: `docs/specs/551-coupon-claim-async/`의 설계 문서

**선행 문서**: [plan.md](./plan.md), [spec.md](./spec.md), [research.md](./research.md), [data-model.md](./data-model.md), [contracts/coupon-claim-api.md](./contracts/coupon-claim-api.md), [quickstart.md](./quickstart.md)

**테스트**: 헌법 IV에 따라 코드로 확인할 수 있는 수용 기준은 테스트 `@DisplayName` 앞에 ID를 붙인다. 부하 측정으로만 확인하는 기준은 측정 기록에 ID를 적는다(plan 복잡도 기록).

**구성**: spec 시나리오 하나가 이야기 하나다. 이야기마다 브랜치와 worktree가 다르다.

## 형식: `[ID] [P?] [이야기] 설명`

- **[P]**: 다른 파일이고 앞 작업에 의존하지 않아 동시에 할 수 있다
- **[US#]**: spec 시나리오 번호
  - US1 락 없음
  - US2 비관적 락·Redis 분산락
  - US3 비동기 접수
  - US4 미발급률
  - US5 수량 확인
  - US6 격리 측정

## 경로 규칙

- **worktree 경로**: `../worktrees/coupon-551-<단계>/`는 Backend 저장소 루트 기준 상대 경로다. 아래에서 `<wt>`라고 쓰면 해당 이야기의 worktree다.
- **코드 경로**: `<wt>` 안의 경로는 저장소 루트 기준이다. 접두어 `cc/`는 `services/commercecore-service/src/`, `pkg/`는 `main/java/com/shoppinglive/commercecore/coupon/`이다.
- **하네스 경로**: `../test-artifacts/coupon-551/harness/`(이하 `H/`)는 저장소 밖이다.

---

## 1단계: 준비

**목적**: 단계별 작업 폴더와 하네스 자리를 만든다

- [x] T001 dev 최신화 후 측정 기준 worktree를 만든다: `git worktree add ../worktrees/coupon-551-db-lock --detach origin/dev`. 커밋 SHA를 `H/runs/README.md`에 적는다 (research 1절)
- [x] T002 [P] 이전 하네스를 복사한다: `../test-artifacts/coupon-four-00f18fe8.IyUCAE/harness/`의 `load.py`, `driver.py`, `run-matrix.py`, `seed.py`, `monitor.py`, `apps.sh`, `nginx.conf`, `mock.cjs`, `tokens.py`, `verify_phase.py`, `check_redis.py`, `source/`를 `H/`로 복사한다. 원본은 고치지 않는다
- [x] T003 [P] Infra `local/` 미들웨어(PostgreSQL, Kafka, Redis)가 떠 있고 `commercecore` DB가 비어 있는지 확인한다. 절차는 [로컬 실행 안내](../../../scripts/local/README.md)를 따른다

---

## 2단계: 기반 (US6 격리 측정)

**목적**: 모든 단계가 같은 입력·환경·검사로 측정되게 한다. 이 단계가 끝나야 어느 이야기든 측정할 수 있다.

**혼자 검증하는 방법**: dev(비관적 락)로 행사 부하 1회를 돌려, 결과에 브랜치·SHA가 남고 정합성 검사가 0을 보고한다.

- [x] T004 [US6] `H/runtime.env`를 만들고, `H/apps.sh`·`H/driver.py`·`H/monitor.py`에 하드코딩된 Lima VM 이름·포트·`/private/tmp` 경로를 이 파일 값으로 바꾼다 (research 7절)
- [x] T005 [US6] `H/seed.py`를 현재 스키마에 맞게 고친다: `coupon_definition.coupon_id`, `coupon_target.sku_id`, 현재 `cart_item`·SKU 테이블. 쿠폰 5,000장·회원 9,000명 행사 시드를 만든다 (`V2026121304__coupon.sql` 기준)
- [x] T006 [US6] `H/verify_phase.py`를 고친다. `member_coupon.claimed_at`을 쓰지 않게 하고, 한도 초과 수, `(coupon_id, member_id)` 중복 수, `issued_count`와 행 수의 차이를 출력한다 (COUPON-CLAIM-02)
- [x] T007 [US6] `H/load.py`의 쿠폰 신청 처리를 고친다. 201·200·202·409·503을 구분해 세고, 202 응답은 `(couponId, memberId, 응답 시각)`으로 `runs/<회차>/accepted.csv`에 남긴다 (contracts/coupon-claim-api.md)
- [x] T008 [US6] `H/run-matrix.py`가 회차를 시작할 때 할 일을 넣는다 (COUPON-CLAIM-23·25)
  - DB·Kafka 토픽·Redis를 초기화하고 앱을 재시작한다
  - 지정한 worktree의 `git rev-parse HEAD`와 jar 해시를 `runs/<회차>/source.json`에 기록한다
- [x] T009 [US6] 단계 사이 입력이 같은지 확인하는 `H/verify_inputs.py`를 고친다. 요청 CSV의 해시, 회원 목록, 예정 시각을 비교한다 (COUPON-CLAIM-24)
- [x] T010 [US6] T001의 dev worktree로 행사 부하 1회를 시험 실행한다. 11-30 A조건(커넥션 30/30, Tomcat 600/600)과 크게 다르지 않은지 `H/runs/README.md`에 적는다

**검사점**: 하네스가 현재 dev에서 돌고 정합성 검사가 동작한다

---

## 3단계: US1 - 락이 없으면 한도보다 많이 발급된다 (P1)

**목표**: 잠금 없는 구현에서 초과 발급을 숫자로 재현한다

**혼자 검증하는 방법**: 한도 100장에 회원 1,000명 동시 신청 후 `verify_phase.py`가 초과 또는 카운터 불일치를 보고한다

- [x] T011 [US1] `git worktree add -b test/#551-coupon-claim-no-lock ../worktrees/coupon-551-no-lock origin/dev`
- [x] T012 [US1] `<wt>/cc/main/java/com/shoppinglive/commercecore/coupon/service/CouponClaimService.java`에서 `findLockedByCouponId`를 잠그지 않는 `findById`로 바꾼다. 다른 규칙은 그대로 둔다 (research 2절)
- [x] T013 [US1] `<wt>/cc/integrationTest/java/com/shoppinglive/commercecore/coupon/service/CouponNoLockPostgresTest.java`를 만든다. `[COUPON-CLAIM-01]` 한도 100장에 서로 다른 회원 1,000명이 동시에 신청하고, `member_coupon` 행 수와 `issued_count`를 기록한다. 초과를 단정하지 않고 값을 출력한다
- [x] T014 [US1] `postgresTest`를 실행하고, 행사 부하 3회(`H/run-matrix.py --stage no-lock`)를 측정한다. 초과 발급 수를 `H/runs/README.md`에 적는다. 0이면 동시성을 높여 다시 잰 뒤 0으로 기록한다 (plan 위험)

**검사점**: 정합성 문제가 실측값으로 남았다

---

## 4단계: US2 - 비관적 락과 Redis 분산락의 한계를 다시 잰다 (P1)

**목표**: 현재 코드 기준 비관적 락과 Redis 분산락의 자원 사용·조회 지연을 같은 부하로 잰다

**혼자 검증하는 방법**: 두 조건 각 3회의 비교표가 채워진다

- [x] T015 [US2] T001 worktree로 행사 부하 3회를 측정한다 (COUPON-CLAIM-03)
  - 측정 항목: Hikari 사용·대기, PostgreSQL 락 대기, Tomcat busy, 조회 타임아웃, 신청 실패 비율, 초기 장바구니 p95
- [x] T016 [P] [US2] `git worktree add -b test/#551-coupon-claim-redis-lock ../worktrees/coupon-551-redis-lock origin/dev`
- [x] T017 [US2] `<wt>/services/commercecore-service/build.gradle.kts`에 Redisson 의존성을 추가한다. `<wt>/cc/main/resources/application.yml`에는 `commercecore.coupon.claim-lock.wait`(기본 10s)와 Redis 주소 설정을 추가한다
- [x] T018 [US2] `<wt>/cc/pkg/service/CouponClaimLock.java`를 만든다. 키는 data-model.md의 4단계 Redis 락 키(`commercecore:coupon:{couponId}:claim-lock`)이고, `tryLock(wait)`로 잡은 뒤 `CouponClaimService.claim`을 부르고 finally에서 해제한다. 트랜잭션은 락 안에서 끝나야 한다 (research 3절)
- [x] T019 [US2] `<wt>/cc/pkg/controller/MemberCouponController.java`의 `claim`이 `CouponClaimLock`을 거치게 바꾼다. 대기 초과 시 던질 예외를 `<wt>/cc/pkg/exception/CouponClaimBusyException.java`에 만들고, `<wt>/cc/pkg/controller/CouponApiExceptionHandler.java`에서 503 `COUPON_CLAIM_BUSY`와 `Retry-After: 1`로 답한다
- [x] T020 [US2] `<wt>/contracts/api/commercecore-service.yaml`의 `claimCoupon`에 503 `COUPON_CLAIM_BUSY`를 추가한다 (contracts/coupon-claim-api.md)
- [x] T021 [US2] `<wt>/cc/integrationTest/java/com/shoppinglive/commercecore/coupon/service/CouponClaimLockRedisTest.java`를 만든다. `@Tag("redis")`를 붙이고 두 테스트를 둔다
  - `[COUPON-CLAIM-05]` 락을 가진 요청이 커밋한 뒤에야 다음 요청이 발급 수를 읽는다
  - `[COUPON-CLAIM-06]` 대기 한도를 넘기면 503이고 `issued_count`가 변하지 않는다
- [x] T022 [US2] `redisTest`를 실행하고, 대기 한도 250ms와 10s로 각각 행사 부하 3회를 측정한다 (COUPON-CLAIM-04)

**검사점**: 동기 처리 세 조건(비관적 락, Redis 250ms, Redis 10s)의 비교표가 현재 코드 기준으로 채워졌다

---

## 5단계: US3 - 쿠폰 받기는 접수만 하고 바로 응답한다 (P1)

**목표**: Kafka(5a)와 Redis Streams(5b) 두 브랜치에서 202 접수와 비동기 발급을 구현한다

**혼자 검증하는 방법**: quickstart "로컬 단건 확인"의 1~5를 두 브랜치에서 각각 통과한다

### 5a Kafka (`feat/#551-coupon-claim-kafka`)

- [x] T023 [P] [US3] `git worktree add -b feat/#551-coupon-claim-kafka ../worktrees/coupon-551-kafka origin/dev`
- [x] T024 [US3] `<wt>/cc/pkg/claim/CouponClaimRequest.java`에 접수 메시지 record를 만든다. 필드는 data-model.md의 발급 접수 메시지(`couponId`, `memberId`, `acceptedAt`)이고, JSON 변환도 이 파일에 둔다
- [x] T025 [US3] `<wt>/cc/pkg/claim/CouponClaimIntake.java`를 만든다 (research 4절)
  - 쿠폰 존재와 발급 기간을 잠금 없이 읽는다. 없으면 404, 기간 밖이면 409다
  - 이미 받은 쿠폰이면 기존 쿠폰을 돌려준다
  - 그 밖이면 큐에 넣는다. 큐에 넣는 방법은 `CouponClaimQueue` 인터페이스 없이 이 브랜치의 Kafka 송신을 직접 부른다
- [x] T026 [US3] `<wt>/cc/pkg/claim/CouponClaimKafkaProducer.java`를 만든다
  - 토픽 `commercecore.coupon-claim.requests.v1`, 키 couponId, `acks=all`, 멱등 전송
  - 전송 완료를 기다리고, 실패하면 `CouponClaimUnavailableException`을 던진다
  - 예외는 `<wt>/cc/pkg/exception/`에 만든다
- [x] T027 [US3] `<wt>/cc/pkg/claim/CouponClaimKafkaWorker.java`를 만든다
  - `@KafkaListener` concurrency 1, 수동 ack
  - `CouponClaimService.claim`을 부르고, `CouponNotClaimableException`이면 기간 종료와 소진을 구분해 끝낸다
  - 오류 처리는 `ConsumerErrorHandlers.deadLettering`을 쓰고, DLT는 `commercecore.coupon-claim.requests.v1.dlt`다
- [x] T028 [US3] `<wt>/cc/main/resources/application.yml`에 토픽·파티션 3·DLT 설정을 추가한다. Infra `local/`의 토픽 선언에 두 토픽이 없으면 앱 시작 시 `NewTopic` 빈으로 만든다
- [x] T029 [US3] `<wt>/cc/pkg/controller/MemberCouponController.java`의 `claim`을 `CouponClaimIntake`로 바꾼다. 접수면 202에 `{couponId, status: ACCEPTED}`, 이미 받은 경우면 200과 기존 쿠폰을 돌려준다. `<wt>/cc/pkg/controller/CouponApiExceptionHandler.java`에는 503 `COUPON_CLAIM_UNAVAILABLE`을 추가한다 (contracts/coupon-claim-api.md)
- [x] T030 [US3] `<wt>/contracts/api/commercecore-service.yaml`의 `claimCoupon` 응답을 계약 초안대로 고친다. 202 스키마를 추가하고 201을 제거한다
- [x] T031 [US3] `<wt>/cc/integrationTest/java/com/shoppinglive/commercecore/coupon/claim/CouponClaimKafkaTest.java`를 만든다. EmbeddedKafka와 H2 통합 테스트로 아래 기준을 확인한다
  - `[COUPON-CLAIM-07]` 202이고 응답 시점에 `member_coupon`이 없다
  - `[COUPON-CLAIM-08]` 처리 뒤 1장 발급, `CouponIssued` outbox 1건
  - `[COUPON-CLAIM-09]` 소진이면 발급 안 함
  - `[COUPON-CLAIM-10]` 처리 시점 기간 종료면 발급 안 함
  - `[COUPON-CLAIM-11]` 재신청 200
  - `[COUPON-CLAIM-12]` 없는 쿠폰 404이고 메시지 없음
  - `[COUPON-CLAIM-26]` 브로커 전송 실패 시 503
  - `[COUPON-CLAIM-27]` 같은 메시지 두 번이면 1장, 이벤트 1건
  - `[COUPON-CLAIM-29]` 반복 실패면 DLT로 가고 뒤 메시지는 처리된다
- [x] T032 [US3] `<wt>/cc/integrationTest/java/com/shoppinglive/commercecore/coupon/claim/CouponClaimWorkerPostgresTest.java`를 만든다. `[COUPON-CLAIM-28]` 커밋 전에 워커가 실패해 재전달되면 1장 발급된다

### 5b Redis Streams (`feat/#551-coupon-claim-streams`)

- [x] T033 [P] [US3] `git worktree add -b feat/#551-coupon-claim-streams ../worktrees/coupon-551-streams origin/dev`
- [x] T034 [US3] `<wt>/services/commercecore-service/build.gradle.kts`에 `spring-boot-starter-data-redis`를 추가하고, `<wt>/cc/main/resources/application.yml`에 Redis 주소와 스트림 설정을 추가한다. 스트림·그룹·dead 스트림 이름은 data-model.md 발급 접수 메시지 절을 따르고, 회수 주기와 최대 전달 횟수 5도 넣는다
- [x] T035 [US3] `<wt>/cc/pkg/claim/CouponClaimRequest.java`와 `<wt>/cc/pkg/claim/CouponClaimIntake.java`를 T024·T025와 같은 모양으로 만든다. 큐 송신은 `XADD`를 직접 부른다
- [x] T036 [US3] `<wt>/cc/pkg/claim/CouponClaimStreamWorker.java`를 만든다 (research 4절 5b)
  - 앱당 스레드 1개가 `XREADGROUP`으로 읽고 `CouponClaimService.claim`을 부른 뒤 `XACK`한다
  - 예약 작업으로 `XAUTOCLAIM`해 멈춘 메시지를 회수한다
  - 전달 5회를 넘은 메시지는 dead 스트림으로 옮기고 `XACK`한다
- [x] T037 [US3] `<wt>/cc/pkg/controller/MemberCouponController.java`, `<wt>/cc/pkg/controller/CouponApiExceptionHandler.java`, `<wt>/contracts/api/commercecore-service.yaml`을 T029·T030과 같게 고친다
- [x] T038 [US3] `<wt>/cc/integrationTest/java/com/shoppinglive/commercecore/coupon/claim/CouponClaimStreamRedisTest.java`를 만든다. `@Tag("redis")`를 붙이고 T031·T032와 같은 ID(07~12, 26~29)를 확인한다. 28은 `XAUTOCLAIM` 회수로, 29는 dead 스트림 이동으로 확인한다

**검사점**: 두 브랜치 모두 단건 확인과 테스트를 통과한다. 측정은 US4 지표를 넣은 뒤 함께 한다

---

## 6단계: US4 - 접수됐지만 발급되지 않은 비율을 본다 (P2)

**목표**: 5a·5b 두 브랜치에 지표를 넣고, 비동기 접수를 측정해 미발급률을 구한다

**혼자 검증하는 방법**: 행사 부하 뒤 지표로 계산한 미발급률과 `accepted.csv`를 DB와 대조한 값이 같다

- [x] T039 [P] [US4] `../worktrees/coupon-551-kafka/cc/pkg/claim/CouponClaimMetrics.java`를 만든다. data-model.md 지표 표의 `accepted`, `rejected`, `processed`, `wait`, `backlog`를 정의된 태그대로 기록한다. `wait`는 메시지 `acceptedAt`부터 커밋까지 잰다. `backlog`는 Kafka consumer lag을 쓴다. `CouponClaimIntake`와 `CouponClaimKafkaWorker`에서 부른다
- [x] T040 [P] [US4] `../worktrees/coupon-551-streams/cc/pkg/claim/CouponClaimMetrics.java`를 같은 이름·태그로 만든다. `backlog`는 `XLEN`과 `XPENDING`을 쓴다
- [x] T041 [US4] 두 브랜치의 통합 테스트에 `[COUPON-CLAIM-14]` 접수 1건, 소진 1건 처리 후 `accepted`·`processed` 값이 맞는지 추가한다. Kafka는 `CouponClaimKafkaTest.java`, Streams는 `CouponClaimStreamRedisTest.java`다
- [x] T042 [US4] `H/monitor.py`가 위 지표를 1초마다 수집하도록 추가하고, `H/verify_phase.py`에 미발급률 대조를 추가한다 (COUPON-CLAIM-15). 대조 대상은 `accepted.csv`와 `member_coupon`이다
- [x] T043 [US4] 5a와 5b를 각각 행사 부하 3회로 측정한다. 측정 항목은 다음과 같다 (COUPON-CLAIM-13·15·16)
  - 접수 응답 p95·p99, 접수부터 발급 p95·p99, 매진 시각, 조회 지연, Tomcat busy, 미발급률, backlog
- [ ] T044 [US4] 워커 장애 시험을 두 방식에서 각각 한다. 발급 커밋 전과 후에 워커가 있는 앱 1대를 죽이고, 유실·중복을 `verify_phase.py`로 확인한다 (COUPON-CLAIM-27·28). 이전 `faults.py`를 참고한다 — 하지 않음. 정상 동작만 측정했다. #569로 옮겼다
- [x] T045 [US4] 측정값으로 5a와 5b 중 하나를 고르고 `docs/adr/0551-1-coupon-claim-queue.md`를 쓴다. 템플릿은 `docs/templates/adr.md`이고, 고른 방식과 버린 방식, 비교 수치, 이전 실험(12-03 Streams 복제 단절 유실)을 적는다. ADR은 계획 문서 브랜치(`docs/#551-coupon-claim-spec`)에 둔다

**검사점**: 큐가 하나로 정해졌다

---

## 7단계: US5 - 발급 가능한 요청만 접수한다 (P2)

**목표**: 고른 큐 브랜치 위에서 Redis로 수량·중복을 먼저 확인한다

**혼자 검증하는 방법**: 한도 100장에 1,000명이 신청하면 202가 100건 이하이고, 행사 부하의 미발급률이 US4보다 낮다

- [x] T046 [US5] `git worktree add -b feat/#551-coupon-claim-gate ../worktrees/coupon-551-gate feat/#551-coupon-claim-<kafka|streams>`. T045에서 고른 쪽에서 갈라낸다. Kafka를 골랐다면 `spring-boot-starter-data-redis`를 추가한다
- [x] T047 [US5] `<wt>/cc/main/resources/coupon/claim-gate.lua`를 만든다 (research 6절). 키는 data-model.md Redis 키 표의 `remaining`과 `claimed`다
  - `claimed`에 회원이 있으면 `DUPLICATE`다
  - `remaining`이 1 미만이면 `SOLD_OUT`이다
  - 둘 다 아니면 `DECR`과 `SADD`를 하고 `ACCEPTED`다
  - `remaining` 키가 없으면 `MISSING`이다
- [x] T048 [US5] `<wt>/cc/pkg/claim/CouponClaimGate.java`를 만든다
  - Lua를 실행한다. `MISSING`이면 DB `issued_count`로 `remaining`을 `SET NX`하고 다시 실행한다
  - 키 만료는 쿠폰 `expires_at`이다 (data-model.md Redis 키 표)
  - Redis 오류면 확인 없이 통과시킨다 (spec 가정)
- [x] T049 [US5] `<wt>/cc/pkg/claim/CouponClaimIntake.java`에서 기간 확인 뒤 `CouponClaimGate`를 부르게 바꾼다
  - 중복이면 200 `{couponId, status: ALREADY_REQUESTED}`, 소진이면 409 `COUPON_NOT_CLAIMABLE`
  - 큐 전송이 실패하면 수량을 되돌리고 503이다
  - 컨트롤러와 `<wt>/contracts/api/commercecore-service.yaml`을 계약 초안의 8단계 열대로 고친다
- [x] T050 [US5] `<wt>/cc/pkg/claim/CouponClaimGate.java`에 되돌림(`INCR remaining`, `SREM claimed`)을 추가한다. 워커 결과가 `ended`·`failed`일 때 부른다. 워커 파일은 고른 큐의 Kafka 또는 Stream 워커다 (data-model.md 처리 결과 표)
- [ ] T051 [US5] `<wt>/cc/pkg/service/CouponRegistrationService.java`의 등록 커밋 뒤 `remaining`을 준비한다. `TransactionSynchronization.afterCommit`을 쓴다 (FR-009) — 하지 않음. 게이트를 ZSet 하나로 바꿔 미리 넣을 수량이 없다(research 6절)
- [x] T052 [US5] `<wt>/cc/integrationTest/java/com/shoppinglive/commercecore/coupon/claim/CouponClaimGateRedisTest.java`를 만든다. `@Tag("redis")`를 붙이고 실제 Redis에서 게이트 단위로 아래 기준을 확인한다. 아래 기준은 `remaining` 카운터 설계 때 쓴 것이라, 지금의 ZSet 게이트에 맞춰 바꿔 확인했다
  - `[COUPON-CLAIM-17]` `[COUPON-CLAIM-18]` 한도까지만 통과하고 그다음은 소진
  - `[COUPON-CLAIM-19]` 같은 회원의 재신청은 중복이고 자리를 더 쓰지 않음
  - `[COUPON-CLAIM-20]` 한도 100에 동시 1,000명이면 통과 100
  - `[COUPON-CLAIM-21]` `[COUPON-CLAIM-26]` 되돌린 자리는 다음 회원이 받고, 늦게 온 처리 끝 표시가 자리를 다시 차지하지 않음
  - `[COUPON-CLAIM-30]` 키를 잃어도 DB 발급 수가 한도면 소진
  - 오래 대기한 신청만 한 번 다시 보내고, Redis에 연결할 수 없으면 확인 없이 통과
  - API 테스트(`CouponClaimKafkaTest`)는 CI에 Redis가 없어 게이트를 우회한 경로만 본다. Redis와 API를 함께 띄운 테스트는 없다
- [x] T053 [US5] `H/check_redis.py`를 현재 키 이름으로 고친다. 부하가 끝난 뒤 `remaining = 한도 - 발급 수`를 확인한다. 행사 부하 3회를 측정한다 (COUPON-CLAIM-22)

**검사점**: 미발급률이 US4보다 낮고 정합성은 0건이다

---

## 8단계: 마무리

- [x] T054 모든 단계 3회 결과를 한 표로 정리한다. Notion "쿠폰 발급 고도화 계획 — 락에서 비동기 접수까지"의 9단계 표와 5·7단계 측정 표를 채우고, 값마다 브랜치와 커밋 SHA를 적는다 (spec SC-006)
- [x] T055 [P] spec 성공 기준 SC-001~007을 측정 결과와 대조해 `H/runs/README.md`에 통과 여부를 적는다. 부하로만 확인한 수용 기준 ID(03·04·13·22·23~25)도 함께 적는다 — `H/runs/README.md` 대신 측정 보고서(`docs/reports/2026-12-19-coupon-claim-load.md`)의 성공 기준 대조에 적었다. SC-004는 미달
- [ ] T056 [P] 각 단계 브랜치에서 `scripts/check.sh --base origin/dev`를 실행하고 결과를 기록한다. 실패나 스킵은 그대로 적는다 — 로컬에 `tree_sitter_java`가 없어 실행하지 못했다. #563~#566의 CI 검사(빌드·테스트·PostgreSQL·Redis 태그 테스트)가 통과한 것으로 대신했다
- [x] T057 단계 브랜치를 원격에 올릴지와 dev 병합 대상을 사용자와 정한다 (FR-012). 병합을 정하면 Frontend 이슈를 만든다 (FR-013) — 실험 브랜치 6개는 원격에 두고 dev에 합치지 않는다. `feat/#551-coupon-claim-gate-userkey`를 나눠 dev에 합친다

---

## 의존과 실행 순서

```text
1단계 준비 ─▶ 2단계 하네스(US6) ─┬─▶ US1 락 없음
                                  ├─▶ US2 비관적 락 / Redis 분산락
                                  └─▶ US3 Kafka ┐
                                       US3 Streams ┴─▶ US4 지표·측정·ADR ─▶ US5 수량 확인 ─▶ 마무리
```

- US1, US2, US3는 서로 독립이다. 모두 dev에서 갈라진다.
- US4는 US3 두 브랜치가 모두 끝나야 한다. US5는 US4의 선택(T045)이 있어야 시작한다.
- 측정 환경은 한 번에 한 단계만 쓸 수 있다. 측정 작업(T010·T014·T015·T022·T043·T044·T053)은 동시에 하지 않는다.

## 동시에 할 수 있는 작업

- T002와 T003
- 2단계가 끝난 뒤의 구현: T011~T013(US1), T016~T021(US2), T023~T032(5a), T033~T038(5b). worktree가 달라 파일이 겹치지 않는다
- T039와 T040
- T055와 T056

## 구현 전략

1. **기준부터 만든다**: 1·2단계와 T015로 현재 코드의 비관적 락 기준값을 얻는다. 이것이 모든 비교의 기준이다
2. **문제를 실측으로 보인다**: US1과 US2로 정합성 문제와 풀 고갈을 현재 코드로 재현한다
3. **핵심 개선**: US3과 US4로 비동기 접수가 조회 지연을 없애는지, 그 대가로 미발급률이 얼마인지 본다. 여기까지가 MVP다
4. **보완**: US5로 미발급률을 줄인다
5. 각 단계가 끝날 때마다 Notion 표를 채워, 중간에 멈춰도 결과가 남게 한다
