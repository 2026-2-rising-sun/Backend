# 데이터 모델: 쿠폰 발급 고도화

**spec**: [spec.md](./spec.md) · **조사**: [research.md](./research.md)

DB 스키마는 바꾸지 않는다. `coupon_definition`, `member_coupon`(`V2026121304__coupon.sql`)이 그대로 발급 원본이다.

## 그대로 쓰는 원본

| 대상 | 원본 | 이번 작업에서의 역할 |
|---|---|---|
| `coupon_definition` (`issuance_limit`, `issued_count`, `starts_at`, `ends_at`) | CommerceCore DB | 워커가 최종 한도·기간을 검사한다. 8단계 Redis 수량을 다시 만들 때 기준이 된다 |
| `member_coupon` (`UNIQUE (coupon_id, member_id)`) | CommerceCore DB | 회원당 한 장 보장. 중복 전달 시 기존 행을 돌려준다 |
| outbox `CouponIssued`, `CouponSoldOut` | CommerceCore DB → `commerce.coupon-info.v1` | 발급 커밋과 같은 트랜잭션에 저장된다. 변경 없음 |

## 발급 접수 메시지 (5a·5b·8)

CommerceCore 안에서만 쓰므로 `contracts/events/`에 두지 않는다.

| 필드 | 형식 | 설명 |
|---|---|---|
| `couponId` | 문자열 | |
| `memberId` | UUID 문자열 | Kafka 메시지 키이기도 하다([ADR 0551-2](../../adr/0551-2-coupon-claim-message-key.md)) |
| `acceptedAt` | ISO-8601 | API가 202를 답하기 직전 시각. 접수부터 처리까지 시간을 잰다 |

- Kafka: 토픽 `commercecore.coupon-claim.requests.v1`, 키 `memberId`, 파티션 3. DLT는 `commercecore.coupon-claim.requests.v1.dlt`
- Redis Streams: 스트림 `commercecore:coupon-claims`, 그룹 `issuers`. 전달 5회 초과 시 `commercecore:coupon-claims:dead`로 옮긴다

### 처리 결과

워커가 `CouponClaimService.claim`을 부른 결과다. 저장하지 않고 지표 태그로만 남긴다.

| 결과 | 조건 | 8단계 Redis 처리 |
|---|---|---|
| `issued` | 새로 발급 | 회원 점수를 0(처리 끝)으로 |
| `already_issued` | 이미 같은 쿠폰을 가짐 (중복 전달 포함) | 회원 점수를 0으로 |
| `sold_out` | 한도 도달 | 회원 점수를 0으로 |
| `ended` | 발급 기간 밖 | 회원을 ZSet에서 뺌 |
| `failed` | 재시도를 다 쓰고 DLT·dead 스트림으로 감 | 회원을 ZSet에서 뺌 |
| (해당 없음) 쿠폰 없음 | 접수 뒤 쿠폰이 사라짐. 쿠폰 삭제 기능이 없어 생기지 않는다 | — |

## Redis 키 (8단계)

판단용 사본이다. 원본은 DB다. 쿠폰마다 ZSet 하나만 둔다.

| 키 | 형식 | 생성 | 변경 |
|---|---|---|---|
| `commercecore:coupon:{couponId}:claimed` | ZSet. 값은 회원 ID, 점수는 접수 시각(ms) 또는 0(처리 끝) | 첫 접수 때. 만료는 쿠폰 `expires_at` | 접수 시 `ZADD`, 처리 끝이면 점수 0, 되돌림이면 `ZREM` |

- 통과 인원은 `max(ZCARD, DB 발급 수)`다. 키를 잃어도 이미 발급한 만큼은 막는다. 한도에 닿으면 소진으로 답한다.
- 점수가 0이 아닌 채 오래 남은 회원(기본 5분)은 `CouponClaimGateSweeper`가 30초마다 다시 큐에 보내 정리한다.
- 처음 계획한 `remaining` 카운터와 회원 집합 두 키는 쓰지 않는다. 두 키를 따로 고치면 되돌림 중 하나만 실패할 때 어긋나서 ZSet 하나로 합쳤다.

## 4단계 Redis 락 키

| 키 | 설명 |
|---|---|
| `commercecore:coupon:{couponId}:claim-lock` | Redisson RLock. 대기 한도는 설정값(250ms, 10s)이고, 임대 시간은 Redisson watchdog에 맡긴다 |

## 지표

| 이름 | 종류 | 태그 | 수용 기준 |
|---|---|---|---|
| `commercecore.coupon.claim.accepted` | counter | `couponId`, `mode` | COUPON-CLAIM-14 |
| `commercecore.coupon.claim.rejected` | counter | `couponId`, `reason`(`sold_out`·`duplicate`·`queue_unavailable`) | COUPON-CLAIM-18·19·26 |
| `commercecore.coupon.claim.processed` | counter | `couponId`, `result` | COUPON-CLAIM-14 |
| `commercecore.coupon.claim.wait` | timer | `result` | COUPON-CLAIM-16 |
| `commercecore.coupon.claim.backlog` | gauge | `mode` (Streams: `XLEN`·`XPENDING`, Kafka: consumer lag) | COUPON-CLAIM-16 |

`mode`는 `kafka` 또는 `streams`다.

미발급률은 `(accepted − processed{result="issued"}) ÷ accepted`로 계산한다. 계산은 큐가 비고 나서 한다.
