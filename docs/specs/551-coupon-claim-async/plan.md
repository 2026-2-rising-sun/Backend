# 구현 계획: 쿠폰 발급 고도화

**브랜치**: `docs/#551-coupon-claim-spec` (계획 문서). 구현은 단계별 실험 브랜치에서 한다 | **작성일**: 2026-12-18 | **spec**: [spec.md](./spec.md)

## 요약

쿠폰 받기 경로를 다섯 방식으로 구현해 같은 행사 부하로 잰다: 락 없음, 비관적 락(현재 dev), Redis 분산락, 비동기 접수(Kafka와 Redis Streams), Redis 수량 확인 후 비동기 접수.

발급 규칙(한도·기간·회원당 한 장, 발급 이벤트 outbox)은 지금의 `CouponClaimService.claim` 하나에 그대로 둔다. 단계마다 바뀌는 것은 그 앞단뿐이다: 잠금 방식, 접수 방식, 큐, 수량 확인.

11-30~12-06 실험 자료(`test-artifacts/coupon-*`)의 하네스와 요청 CSV를 다시 쓴다. 다만 그때 구현은 재설계 이전 코드 위의 patch로만 남아 있어, 현재 dev 위에 새로 쓴다. 근거는 [research.md](./research.md)에 있다.

## 기술 맥락

**언어/버전**: Java 21, Spring Boot 3.5.16

**주요 의존성**:
- 있음: Spring Kafka, Spring Data JPA, Micrometer(Prometheus)
- 추가: Redisson(4단계 브랜치만), Spring Data Redis(5b·8단계 브랜치만)

**저장소**:
- PostgreSQL `commercecore` DB. 스키마 변경 없음
- Kafka: 토픽 `commercecore.coupon-claim.requests.v1`과 DLT 추가
- Redis: Infra 로컬, `appendonly yes`

**테스트**:
- JUnit 5
- PostgreSQL `postgresTest`
- EmbeddedKafka `integrationTest`
- `redisTest`(`COMMERCECORE_REDIS_TEST=1`)

**대상 플랫폼**: 로컬 측정 환경. Lima VM에 CommerceCore 3대와 Nginx를 두고, 미들웨어는 Infra `local/`을 쓴다

**프로젝트 유형**: 마이크로서비스 웹 백엔드. 이번 변경은 CommerceCore 하나다

**성능 목표**: 절대 수치 목표를 두지 않는다. 단계 사이 비교로 판정한다(spec SC-003·004·005). 비관적 락을 현재 코드로 다시 잰 값이 기준이다

**제약**:
- 접수 경로에서 DB 쓰기를 하지 않는다
- 발급 규칙은 `CouponClaimService` 한 곳에만 둔다
- dev의 쿠폰 받기 동작과 `contracts/` 원본은 바꾸지 않는다(FR-012)

**규모**: 쿠폰 5,000장, 회원 9,000명, 430초 36,187건, 단계별 3회

## 헌법 확인

| 원칙 | 확인 | 판정 |
|---|---|---|
| I. 서비스 경계와 원본 소유 | 발급 원본은 계속 CommerceCore DB다. Redis 수량은 판단용 사본이고 DB로 다시 만든다. 다른 서비스 테이블을 읽지 않는다 | 통과 |
| II. 계약이 원본이다 | API 응답(201→202)이 실험 브랜치에서 바뀐다. 초안은 [contracts/coupon-claim-api.md](./contracts/coupon-claim-api.md)이고, 실험 브랜치에서는 `contracts/api` 원본도 같이 고친다. dev 원본은 병합을 정할 때 고친다. 이벤트 계약 변경 없음 | 통과 (조건부) |
| III. 실패와 복구를 먼저 정한다 | 큐 적재 실패, 중복 전달, 워커 중단, 반복 실패, Redis 수량 유실을 spec 실패 표와 research 4·6절에서 정했다. 202는 브로커 확인 뒤에만 답한다 | 통과 |
| IV. 수용 기준은 테스트 이름으로 | 코드로 확인할 수 있는 기준은 `@DisplayName`에 ID를 붙인다. 부하 측정으로만 확인하는 기준(03·04·13·22·23~25)은 측정 기록에 ID를 적는다 | 예외 있음. 아래 복잡도 표 |
| V. 현재 동작은 코드에 | 측정 결과는 Notion에, 큐 선택은 ADR에 둔다. spec 폴더는 남긴다 | 통과 |
| VI. 단순하게 | 결과 테이블, 결과 조회 API, 접수 기록 테이블을 만들지 않는다. 같은 일을 두 큐로 구현하는 것은 spec이 요구한 비교다 | 통과 |

설계 뒤 다시 확인: data-model과 계약 초안이 위 판정을 바꾸지 않는다.

## 단계별 변경

| 단계 | 브랜치 (기준) | CommerceCore 변경 | 테스트 | 수용 기준 |
|---|---|---|---|---|
| 0 하네스 | 저장소 밖 `test-artifacts/coupon-551/harness/` | 없음 | 비관적 락 1회 시험 실행 | 23·24·25 |
| 1 락 없음 | `test/#551-coupon-claim-no-lock` (dev) | `claim`이 잠그지 않는 조회를 쓴다 | `postgresTest` 동시 신청 | 01·02 |
| 2·3 비관적 락 | dev `552668d3` | 없음 | 기존 `CouponPostgresTest` | 03 |
| 4 Redis 분산락 | `test/#551-coupon-claim-redis-lock` (dev) | 컨트롤러 앞단에 Redisson 락, 대기 한도 설정, 503 `COUPON_CLAIM_BUSY` | `redisTest` 락 해제 시점, 대기 초과 | 04·05·06 |
| 5a Kafka | `feat/#551-coupon-claim-kafka` (dev) | 접수 API(202), Kafka producer, 워커 리스너, DLT, 지표 | `integrationTest` 접수·중복 전달·DLT, `postgresTest` 워커 | 07~16·26~29 |
| 5b Streams | `feat/#551-coupon-claim-streams` (dev) | 접수 API(202), `XADD`, 워커, `XAUTOCLAIM`, dead 스트림, 지표 | `redisTest` 접수·회수·dead | 07~16·26~29 |
| 8 수량 확인 | `feat/#551-coupon-claim-gate` (5a 또는 5b) | Lua 확인·차감, 등록 시 수량 준비, 되돌림, 키 재생성 | `redisTest` 동시 1,000명 / 한도 100 | 17~22·26·30 |

5a와 5b는 같은 접수 API 모양과 같은 워커 처리 함수를 쓴다. 다른 것은 큐 송수신 부분뿐이다. 둘은 서로 다른 브랜치라 코드를 공유하지 않는다. 같은 파일 이름과 구조로 써서 비교하기 쉽게 한다.

## 프로젝트 구조

### 문서

```text
docs/specs/551-coupon-claim-async/
├── spec.md
├── plan.md                         # 이 문서
├── research.md                     # 이전 실험 자료와 단계별 설계 결정
├── data-model.md                   # 메시지, Redis 키, 지표
├── quickstart.md                   # 단계별 검증과 측정 순서
├── contracts/coupon-claim-api.md   # 쿠폰 받기 응답 변경 초안
└── checklists/requirements.md
```

### 소스 (단계 브랜치에서 바뀌는 곳)

```text
services/commercecore-service/
├── build.gradle.kts                              # 4: Redisson, 5b·8: spring-boot-starter-data-redis
├── src/main/java/com/shoppinglive/commercecore/coupon/
│   ├── controller/MemberCouponController.java    # 4: 락, 5·8: 202 접수
│   ├── controller/CouponApiExceptionHandler.java # 503 코드 추가
│   ├── repository/CouponDefinitionRepository.java# 1: 잠그지 않는 조회
│   ├── service/CouponClaimService.java           # 규칙 유지. 1단계만 조회 방식 변경
│   └── claim/                                    # 5·8 신규: 접수, 큐 송수신, 워커, 지표, 수량 확인
├── src/main/resources/application.yml            # 큐·락·Redis 설정
├── src/main/resources/coupon/claim-gate.lua      # 8
└── src/{test,integrationTest}/java/.../coupon/   # 수용 기준 테스트
contracts/api/commercecore-service.yaml           # 4·5·8 실험 브랜치에서 claimCoupon 응답 수정
```

**구조 결정**: 새 패키지 `coupon/claim/`에 비동기 접수를 모은다. 기존 `CouponClaimService`는 워커가 부르는 발급 처리로 그대로 쓴다. 서비스나 모듈은 늘리지 않는다.

## 순서와 의존

1. 하네스를 고치고 dev(비관적 락)로 시험 실행한다. 모든 단계가 이것에 의존한다.
2. 1단계와 4단계: dev에서 독립적이라 병렬로 할 수 있다.
3. 5a와 5b: dev에서 독립적이라 병렬로 할 수 있다. 측정 뒤 하나를 고르고 ADR을 쓴다.
4. 8단계: 고른 큐 브랜치 위에서 한다.
5. 9단계: 모든 단계의 3회 측정을 한 표로 정리하고 Notion에 기록한다.

## 위험

- **하네스 이전 비용**: 이전 하네스는 Lima VM 이름, 포트, 예전 스키마에 묶여 있다. 고치는 데 시간이 든다. 0단계를 먼저 끝내고 비관적 락 1회로 이전 결과와 크게 다르지 않은지 확인한다.
- **1단계 재현 실패**: `UNIQUE` 제약과 행 잠금이 없어도 갱신 유실이 드물면 초과 발급이 측정되지 않을 수 있다. 그때는 동시성을 높여 다시 재고, 그래도 0이면 0으로 기록한다.
- **Kafka 파티션 3개와 앱 3대**: 키를 couponId로 두면 행사 부하(쿠폰 1종)에서는 앱 1대의 워커만 일한다. 이것이 매진 시간 차이로 나타날 수 있으니 측정 결과 해석에 적는다.

## 복잡도 기록

| 예외 | 필요한 이유 | 더 단순한 대안을 버린 이유 |
|---|---|---|
| 같은 접수 기능을 Kafka와 Redis Streams 두 번 구현 | spec FR-006이 두 방식을 측정으로 비교하라고 정했다 | 조사만으로 고르면 우리 환경의 수치가 없다 |
| 일부 수용 기준을 테스트가 아닌 측정 기록으로 확인 | 부하·자원 사용량은 단위·통합 테스트로 재현할 수 없다 | 테스트로 흉내 내면 측정과 다른 값이 나온다 |
