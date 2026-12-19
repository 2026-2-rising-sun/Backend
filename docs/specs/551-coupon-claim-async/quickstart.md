# 검증 안내: 쿠폰 발급 고도화

**spec**: [spec.md](./spec.md) · **설계**: [research.md](./research.md), [data-model.md](./data-model.md), [계약 초안](./contracts/coupon-claim-api.md)

단계마다 같은 순서로 확인한다: 테스트 → 로컬 단건 확인 → 행사 부하 3회 → 정합성 대조 → 기록.

## 준비

- Infra `local/` 미들웨어를 띄운다. PostgreSQL, Kafka, Redis가 필요하다. 절차는 [로컬 실행 안내](../../../scripts/local/README.md)를 따른다.
- 부하 하네스는 저장소 밖 `test-artifacts/coupon-551/harness/`에 둔다. 출발점은 `test-artifacts/coupon-four-00f18fe8.IyUCAE/harness/`이고, 고칠 점은 [research.md 7절](./research.md#7-측정-환경)에 있다.
- 행사 입력은 `harness/source/`의 요청 CSV다. 모든 단계가 같은 파일을 쓴다(COUPON-CLAIM-24).

## 단계 worktree 만들기

Backend 저장소 루트에서 실행한다.

```sh
git fetch origin
git worktree add ../worktrees/coupon-551-db-lock --detach origin/dev
git worktree add -b test/#551-coupon-claim-no-lock ../worktrees/coupon-551-no-lock origin/dev
```

나머지 단계도 [research.md 1절](./research.md#1-단계별-브랜치와-작업-폴더)의 표대로 만든다. 측정은 해당 worktree에서 빌드한 jar만 쓴다(COUPON-CLAIM-23).

```sh
cd ../worktrees/coupon-551-<단계>
./gradlew :services:commercecore-service:bootJar
git rev-parse HEAD   # 측정 기록에 남긴다
```

## 테스트

worktree마다 해당하는 검사를 실행한다. 격리된 DB·Redis 환경 변수는 [도구 안내](../../guides/tooling.md#postgresqlredis-환경)를 따른다.

```sh
scripts/check.sh --base origin/dev
./gradlew :services:commercecore-service:postgresTest      # 1·2단계 동시성, 워커 중복 처리
./gradlew :services:commercecore-service:integrationTest   # 5a Kafka 접수·DLT
COMMERCECORE_REDIS_TEST=1 ./gradlew :services:commercecore-service:redisTest   # 4·5b·8
```

## 로컬 단건 확인 (5a·5b·8)

1. 판매자 토큰으로 한도 1장짜리 쿠폰을 등록한다.
2. 회원 A가 `POST /v1/coupons/{couponId}/claims`를 호출한다. 결과는 202다.
3. 잠시 뒤 A의 `GET /v1/me/coupons`에 쿠폰이 보이고, Notification에 발급 알림이 생긴다.
4. 회원 B가 신청한다.
   - 5a·5b: 202를 받지만 쿠폰함에 나타나지 않는다. 지표 `processed{result="sold_out"}`가 1 늘어난다.
   - 8: 409 `COUPON_NOT_CLAIMABLE`을 받는다.
5. A가 다시 신청한다.
   - 5a·5b: 200과 기존 쿠폰을 받는다.
   - 8: 200 `ALREADY_REQUESTED`를 받는다.

## 행사 부하

| 항목 | 값 |
|---|---|
| 앱 | CommerceCore 3대, Nginx 라운드로빈, 앱당 2 vCPU·2GiB, Tomcat 200, Hikari 10 |
| 입력 | 쿠폰 5,000장, 회원 9,000명, 430초 동안 36,187건(쿠폰 신청 10,154건) |
| 함께 보내는 조회 | 초당 장바구니 12, 주문 내역 9, 쿠폰 목록 7, 쿠폰함 3 |
| 반복 | 단계별 3회. 회차마다 DB·Kafka·Redis 초기화와 앱 재시작(COUPON-CLAIM-25) |

## 정합성 대조

부하가 끝나고 큐가 빌 때까지 기다린 뒤 확인한다.

- 한도 초과: `member_coupon` 행 수 > `issuance_limit`인 쿠폰 수
- 회원당 중복: `(coupon_id, member_id)` 중복 수 (UNIQUE 제약이 있으므로 0이어야 한다)
- 카운터 불일치: `issued_count`와 `member_coupon` 행 수의 차이
- 미발급률(5a·5b·8): 부하 발생기가 남긴 202 목록과 `member_coupon`을 대조한 값과, 지표로 계산한 값이 같은지(COUPON-CLAIM-15)
- Redis(8): `remaining`이 `한도 - 발급 수 - 처리 대기 수`와 같은지

## 기대 결과

| 단계 | 기대 |
|---|---|
| 1 락 없음 | 초과 발급 또는 카운터 불일치가 0보다 크다 |
| 2·3 비관적 락 | 정합성 0건. Hikari 대기와 Tomcat busy가 한도까지 찬다 |
| 4 Redis 분산락 | 정합성 0건. Hikari 대기는 줄지만 Tomcat busy는 한도까지 찬다 |
| 5a·5b 비동기 | 정합성 0건. Tomcat busy가 한도에 닿지 않고 조회 지연이 줄어든다. 미발급률이 크다 |
| 8 수량 확인 | 정합성 0건. 접수는 5,000건 이하이고 미발급률이 5단계보다 낮다 |

## 기록

- 단계별 3회 결과를 Notion "쿠폰 발급 고도화 계획" 페이지의 9단계 표에 채운다. 값마다 브랜치와 커밋 SHA를 적는다.
- 5a와 5b 중 고른 방식은 ADR로 남긴다.
