# 조사: 쿠폰 발급 고도화

**spec**: [spec.md](./spec.md) · **작성일**: 2026-12-18

## 0. 이미 있는 실험 자료

11-30~12-06에 같은 주제로 실험한 자료가 저장소 밖 `shoppinglive/test-artifacts/coupon-*`에 남아 있다. 이번 작업은 이 자료를 출발점으로 쓴다.

| 자료 | 위치 (`test-artifacts/` 아래) | 이번에 쓰는 방법 |
|---|---|---|
| 통합 부하 하네스 (동기 락, Redis 락, Kafka, Streams) | `coupon-four-00f18fe8.IyUCAE/harness/` | 복사해서 현재 스키마·API에 맞게 고친다 |
| 행사·단계 요청 CSV | `coupon-four-00f18fe8.IyUCAE/harness/source/` | 그대로 쓴다. 모든 단계의 같은 입력 |
| Redis 분산락 구현 | `coupon-four-00f18fe8.IyUCAE/sync_lock_kafka-experiment.patch` (`CouponClaimLock`) | 참고만 한다. 재설계 이전 코드(c8e3b01a) 기준이라 그대로 적용되지 않는다 |
| Kafka 비동기 발급 | 같은 patch, `coupon-kafka-fifo-00f18fe8.Ssquo0/fifo.patch` | 참고. 키를 couponId로 둔 FIFO 결과를 따른다 |
| Redis Streams 발급 | `coupon-four-00f18fe8.IyUCAE/streams-experiment.patch` | 참고 |
| 정합성 검사 | `harness/verify_phase.py`, `check_redis.py`, `audit-four.py` | 현재 컬럼에 맞게 고친다 |

이전 구현은 git 커밋으로 남아 있지 않고 patch 파일로만 있다. 모두 `CouponOffer`, `V120`/`V121` 같은 재설계 이전 구조를 쓰므로, 이번에는 현재 dev(`CouponDefinition`, `MemberCoupon`, `V2026121304__coupon.sql`) 위에 새로 쓴다.

이전 실험 결과 중 이번 설계에 반영한 것:

- 12-06 four: 1,000 RPS에서 동기 락·Redis 락은 Tomcat 600개를 모두 썼고, Streams는 12개, Kafka는 169개를 썼다. 비동기 두 방식 모두 조회 지연을 막았다
- 12-06 kafka-fifo: Kafka 키를 couponId로 두면 같은 쿠폰은 한 파티션에서 순서대로 처리된다. 워커를 커밋 전후로 죽여도 초과 발급이 없었다
- 12-03 streams: Redis 복제 단절 뒤 승격하는 시험에서 202로 접수한 1건이 사라졌다
- 이전 구현은 결과 테이블과 결과 조회 API를 두었다. 이번 spec은 결과 조회 API를 범위에서 뺐으므로 이 부분은 가져오지 않는다

## 1. 단계별 브랜치와 작업 폴더

- **결정**: dev `552668d3`에서 단계별 브랜치를 갈라 `shoppinglive/worktrees/coupon-551-<단계>`에 worktree를 만든다. 수량 확인 단계는 5단계에서 고른 큐 브랜치에서 가른다.
- **이유**: 측정마다 어느 코드로 잰 값인지 커밋 SHA로 남는다. 이전 실험은 미커밋 변경으로 측정해 지금 코드를 다시 만들 수 없었다.
- **버린 대안**: 한 브랜치에서 설정값으로 방식을 바꾸기. 이전 실험이 이렇게 했고, 조건별 코드가 섞여 재현이 어려웠다.

| 단계 | 브랜치 | worktree | 기준 |
|---|---|---|---|
| 1 락 없음 | `test/#551-coupon-claim-no-lock` | `worktrees/coupon-551-no-lock` | dev |
| 2·3 비관적 락 | 브랜치 없음. dev 커밋을 그대로 잰다 | `worktrees/coupon-551-db-lock` (detached) | dev |
| 4 Redis 분산락 | `test/#551-coupon-claim-redis-lock` | `worktrees/coupon-551-redis-lock` | dev |
| 5a Kafka 접수 | `feat/#551-coupon-claim-kafka` | `worktrees/coupon-551-kafka` | dev |
| 5b Redis Streams 접수 | `feat/#551-coupon-claim-streams` | `worktrees/coupon-551-streams` | dev |
| 8 수량 확인 + 접수 | `feat/#551-coupon-claim-gate` | `worktrees/coupon-551-gate` | 5a 또는 5b |
| 하네스 | 저장소 밖 | `test-artifacts/coupon-551/harness/` | — |

브랜치 이름이 단계별 이슈 없이 #551을 함께 쓰는 것은, 단계별 이슈를 tasks에서 만들면 그 번호로 바꾼다.

## 2. 1단계: 락 없이 초과 발급 재현

- **결정**: `findLockedByCouponId` 대신 잠그지 않는 조회로 바꾸고 나머지는 그대로 둔다.
- **이유**: `member_coupon`의 `UNIQUE (coupon_id, member_id)` 때문에 회원당 중복은 DB가 막는다. 초과 발급은 JPA 변경 감지로 `issued_count`를 덮어쓰는 갱신 유실로 생긴다. 이 경우 `issued_count`는 한도 안에 있고 `member_coupon` 행 수가 한도를 넘는다. `issued_count` CHECK 제약은 이것을 막지 못한다.
- **확인할 것**: 실제로 행 수가 한도를 넘는지, 아니면 다른 원인(UNIQUE 충돌로 인한 500 등)이 먼저 나는지를 측정값으로 남긴다.

## 3. 4단계: Redis 분산락

- **결정**: Redisson `RLock`을 쿠폰별 키로 잡고, 대기 한도를 넘으면 503과 `Retry-After: 1`로 답한다. 발급 트랜잭션은 락 안에서 별도로 열고 커밋한 뒤 락을 푼다. 대기 한도는 250ms와 10초 두 값으로 잰다.
- **이유**: 이전 구현과 같은 방식이라 11-30 결과와 비교할 수 있다. 락이 커밋보다 먼저 풀리면 다음 요청이 커밋 전 값을 읽는다(컬리 기술 블로그 사례). 그래서 컨트롤러 쪽에서 락을 잡고 그 안에서 트랜잭션 서비스를 부른다.
- **버린 대안**: Spring Data Redis로 `SET NX`와 재시도를 직접 구현. 대기·해제 알림을 직접 만들어야 한다.

## 4. 5단계: 비동기 접수 공통 흐름

- **결정**:
  1. API가 쿠폰 존재와 이미 받은 쿠폰인지를 잠금 없이 읽는다. 없으면 404, 이미 있으면 지금처럼 200과 기존 쿠폰을 돌려준다.
  2. 그 밖이면 큐에 `{couponId, memberId, acceptedAt}`을 넣고, 브로커가 받았다는 확인을 기다린 뒤 202로 답한다. 넣지 못하면 503이다.
  3. 워커가 메시지를 꺼내 지금의 `CouponClaimService.claim`을 그대로 부른다. 한도·기간·중복 검사와 발급 이벤트 outbox는 바뀌지 않는다.
  4. 커밋이 끝난 뒤 큐에 처리 완료를 표시한다.
- **이유**: 발급 규칙을 한 곳(`CouponClaimService`)에 둔다. 같은 메시지가 두 번 와도 `claim`이 기존 쿠폰을 돌려주므로 중복 발급이 없다(COUPON-CLAIM-27).
- **outbox를 쓰지 않는 이유**: outbox에 쓰려면 접수 요청마다 DB 커넥션과 트랜잭션이 필요하다. 이번 목표가 접수 경로에서 DB 쓰기를 빼는 것이므로 브로커에 바로 보낸다. 대신 브로커 확인을 받기 전에는 202로 답하지 않는다.
- **이미 받은 쿠폰 확인을 API에서 하는 이유**: 재신청에 지금과 같은 200을 돌려주라는 spec 가정을 지킨다. 잠금 없는 단건 조회라 커넥션을 짧게만 쓴다. 측정에서 이 조회가 병목이면 8단계 Redis 확인으로 옮긴다.
- **버린 대안**:
  - 결과 테이블과 결과 조회 API: spec에서 범위 밖으로 정했다.
  - 서버가 결과까지 기다리는 비동기 응답(DeferredResult): 미발급 문제가 드러나지 않고, spec이 202로 정했다.

### 5a Kafka

- **결정**:
  - 토픽 `commercecore.coupon-claim.requests.v1`, 키 memberId(처음 계획은 couponId), 파티션 3개
  - producer `acks=all`, 멱등 전송
  - 리스너는 앱당 concurrency 1, 수동 ack로 커밋 뒤 오프셋 커밋
  - 오류 처리는 공통 `ConsumerErrorHandlers.deadLettering`. DB 연결 장애는 계속 재시도하고, 그 밖의 실패는 5회 뒤 DLT로 보낸다
- **이유**: 프로젝트가 이미 Kafka와 DLT 절차를 운영한다. 처음에는 키를 couponId로 두어 같은 쿠폰을 한 워커가 순서대로 처리하게 했다(12-06 fifo 결과). 측정에서 해시가 겹친 쿠폰끼리 줄을 서고 쿠폰 하나가 워커 1개 속도에 묶여, 게이트를 넣은 뒤 memberId로 바꿨다([ADR 0551-2](../../adr/0551-2-coupon-claim-message-key.md)).
- **한계**: 같은 쿠폰 행을 두고 커넥션 (워커 수 − 1)개가 잠금을 기다린다.

### 5b Redis Streams

- **결정**:
  - 스트림 `commercecore:coupon-claims`, 소비자 그룹 `issuers`, 앱당 워커 스레드 1개
  - `XADD`가 성공해야 202
  - 처리 후 `XACK`
  - 주기적으로 `XAUTOCLAIM`으로 멈춘 메시지를 회수한다
  - 전달 횟수가 5회를 넘으면 `commercecore:coupon-claims:dead`로 옮기고 실패로 센다
- **이유**: 이전 실험과 같은 구조다. Redis는 Infra 로컬에 `appendonly yes`로 떠 있다.
- **한계**: 스트림 하나라서 쿠폰별 순서 보장이 없다. 같은 쿠폰의 동시 처리는 DB 행 잠금으로 직렬화되며, 워커가 앱당 1개라 경합은 최대 3이다. 복제 단절 시 유실 가능성은 측정하지 않고 비교표에 이전 실험 결과로만 적는다.

### 비교 방법

같은 행사 부하를 3회씩 돌려 아래 값으로 고른다. 결정은 [ADR 0551-1](../../adr/0551-1-coupon-claim-queue.md)에 남겼다.
- 접수 응답 p95·p99
- 접수부터 발급까지 p95·p99
- 매진까지 걸린 시간
- 조회 지연
- 워커를 커밋 전후로 죽였을 때의 유실·중복

## 5. 미발급률 지표

- **결정**: Micrometer 지표를 추가한다. 이름은 [data-model.md](./data-model.md)에 있다.
  - `commercecore.coupon.claim.accepted` (쿠폰별)
  - `commercecore.coupon.claim.processed` (결과 태그 `issued`·`already_issued`·`sold_out`·`ended`·`failed`)
  - `commercecore.coupon.claim.wait` (접수부터 처리까지 시간)
  - 큐 적체: Kafka는 consumer lag, Streams는 `XLEN`과 `XPENDING`을 게이지로 둔다
- **DB 대조**: 부하 발생기가 202 응답을 회원·쿠폰별로 남기고, 끝난 뒤 `member_coupon`과 대조한다. 지표와 대조 값이 같아야 한다(COUPON-CLAIM-15).
- **이유**: 접수 기록 테이블을 따로 두면 접수 경로에 DB 쓰기가 다시 생긴다.
- **한계**: 지표의 쿠폰 태그는 측정용이다. 쿠폰 수가 많아지면 태그 수가 늘어나므로, 운영에 쓰려면 태그를 빼야 한다.

## 6. 8단계: Redis 수량 확인

- **결정**: Lua 스크립트 하나로 확인과 기록을 한 번에 한다. 키는 쿠폰별 ZSet 하나다([data-model.md](./data-model.md#redis-키-8단계)).
  - 회원이 ZSet에 있으면 중복으로 답한다
  - `max(ZCARD, DB 발급 수)`가 한도 이상이면 소진으로 답한다
  - 둘 다 아니면 회원을 접수 시각 점수로 넣고 접수로 넘긴다
- **되돌림**: 워커가 발급하지 못하면(기간 종료·실패) 회원을 뺀다. 발급·중복·소진으로 끝나면 점수를 0으로 바꾼다.
- **큐에 넣지 못한 경우**: 회원을 빼고 503으로 답한다(COUPON-CLAIM-26).
- **Redis가 응답하지 않는 경우**: 수량 확인 없이 5단계처럼 접수한다. 이번에는 측정하지 않는다(spec 가정).
- **처음 계획과 달라진 점**: `remaining` 카운터와 회원 집합 두 키로 계획했다. 되돌림에서 두 키 중 하나만 고쳐지면 어긋나고, 쿠폰 등록 때 수량을 미리 넣는 단계도 필요했다. ZSet 하나에 통과 인원을 두고 DB 발급 수와 비교하면 미리 넣을 값이 없다.
- **이유**: 확인과 기록 사이에 다른 요청이 끼어들면 접수가 한도를 넘는다. 올리브영은 Lua가 처리량을 21% 낮춰 이중 카운터를 골랐지만, 우리 부하에서 차이가 문제인지 아직 모른다.
- **버린 대안**:
  - `GET` 뒤 `INCR`: 원자적이지 않다.
  - `WATCH`/`MULTI`: 경합이 심하면 재시도가 폭증한다.

## 7. 측정 환경

- **결정**: 11-30·12-06 실험과 같은 구성을 쓴다. 측정 값을 이전 결과와 나란히 놓을 수 있다.
  - 앱: Lima VM(8 vCPU, 10GiB)에 CommerceCore 3대, Nginx 라운드로빈
  - 앱 1대: 2 vCPU·2GiB, Tomcat 200, Hikari 10
  - 미들웨어: PostgreSQL·Kafka·Redis는 Infra `local/` 구성을 쓴다
  - 회원 인증: `mock.cjs`로 대신한다
- **확인할 것**: 하네스의 Lima VM 이름, 포트, `/private/tmp` 경로는 하드코딩되어 있으니 `runtime.env`로 뺀다. seed와 검증 스크립트는 현재 스키마(`coupon_definition.coupon_id`, `coupon_target.sku_id`, `member_coupon`에 `claimed_at` 없음)에 맞게 고친다.

## 8. 테스트

- 수용 기준 ID를 `@DisplayName`에 붙인다.
- 단위 테스트: 메시지 변환, Lua 결과 해석.
- PostgreSQL 통합 테스트(`postgresTest`): 1·2단계 동시성 재현, 워커 중복 처리.
- Kafka 통합 테스트(`integrationTest`, EmbeddedKafka): 5a 접수·DLT.
- Redis 통합 테스트(`redisTest`): 5b·8.
- 부하 측정으로만 확인하는 기준(COUPON-CLAIM-03·04·13·22·23~25)은 측정 결과로 확인하고, 테스트 이름 대신 Notion 측정 기록에 ID를 적는다.
