# 계약 변경 초안: 쿠폰 받기 (비동기 접수 브랜치)

원본은 `contracts/api/commercecore-service.yaml`의 `claimCoupon`(`POST /v1/coupons/{couponId}/claims`)이다. 이 초안은 5a·5b·8단계 실험 브랜치에서만 적용한다. dev의 원본은 병합을 정할 때 고친다(spec FR-012).

## 바뀌는 응답

| 상태 | 지금 (dev) | 5a·5b 비동기 접수 | 8 수량 확인 + 접수 |
|---|---|---|---|
| 201 | 새 쿠폰 발급, 본문 `MemberCouponEnvelope` | 쓰지 않음 | 쓰지 않음 |
| 202 | 없음 | 접수됨. 본문 `{ success: true, data: { couponId, status: ACCEPTED }, error: null }` | 같음 |
| 200 | 이미 받은 쿠폰, 본문 `MemberCouponEnvelope` | 같음 (발급된 쿠폰이 DB에 있을 때) | 이미 접수했거나 받은 회원. 본문 `{ couponId, status: ALREADY_REQUESTED }` |
| 404 | 쿠폰 없음 | 같음 | 같음 |
| 409 `COUPON_NOT_CLAIMABLE` | 기간 밖 또는 소진 | 기간 밖일 때만. 소진은 접수 후 워커에서 판단 | 기간 밖 또는 Redis 남은 수량 0 |
| 503 | 인증 확인 불가 | 추가: `COUPON_CLAIM_UNAVAILABLE`. 큐에 넣지 못함 | 같음 |

- 4단계(Redis 분산락)는 201·200·409를 그대로 쓰고, 503 `COUPON_CLAIM_BUSY`(`Retry-After: 1`)만 더한다.
- 202 응답은 발급을 약속하지 않는다. 발급되면 기존 `CouponIssued` 이벤트로 알림이 가고 `/v1/me/coupons`에 나타난다. 미발급은 따로 알리지 않는다.
- 기간 검사를 API에서 할 때는 잠금 없는 조회로 한다. 워커도 다시 검사한다.

## 이벤트

`contracts/events/commerce-coupon-info.yaml` 변경 없음. `CouponIssued`, `CouponSoldOut`의 내용과 발행 시점(발급 커밋과 같은 트랜잭션의 outbox)이 같다.

접수 메시지(`commercecore.coupon-claim.requests.v1`, Redis 스트림)는 CommerceCore 안에서만 쓰므로 `contracts/events/`에 두지 않는다. 형식은 [data-model.md](../data-model.md#발급-접수-메시지-5a5b8)에 있다.

## 소비자 영향

- Frontend: 201 대신 202를 받는다. 쿠폰 받기 버튼의 결과 문구와 쿠폰함 갱신을 바꿔야 한다. 병합을 정할 때 Frontend 이슈를 만든다.
- 다른 서비스: 영향 없음.
