# 결제 수용 기준

상태: 진행 중
검증: [결제 재설계 실행 계획](../../../../worklog/plans/active/337-payment-redesign/README.md)
검증 방식: 혼합
근거: [결제 1차 워크로그](../../../../worklog/2026-11-13.md#338-토스-샌드박스-확인-도구와-실제-키-테스트) · [결제 1차 종료 검증](../../../../worklog/plans/active/337-payment-redesign/phase1-payment.md#종료-검증)

결제 생성·결제창·승인·결과 불명 복구·만료와 PG 장애 대응(PG 라우팅·서킷 브레이커)을 다룬다. 환불은 [환불](refund.md), 분개는 [원장](ledger.md)에 있다.

- 설계 근거: [Payment 목표 설계](../design.html) — `#f1`–`#f6`, `#api`, `#states`, `#toss`, `#mapping`. `EC n`은 그 문서 `#edge` 표의 번호다.
- 결제 1차(PR #352–#359)에서 구현했다. 자동 테스트(`@DisplayName`의 ID)와 실제 토스 테스트 키 확인(#366)이 검증이다. Commerce 쪽 기준은 [주문·결제](../../../flows/requirements/order-payment.md)에 있다([ADR 0337-2](../../../../adr/0337-2-payment-replacement.md)).
- ID는 바꾸지 않는다. 테스트 `@DisplayName`에 ID를 넣는다. 예: `"[PAY-CREATE-03] 같은 orderRef에 금액이 다르면 거절한다"`.
- `(제안)` 표시 오류 코드는 원본에 없어 새로 정한 값이다.
- `PAY-ROUTE-*`·`PAY-CB-*`·`PAY-DATA-04`는 PG 장애 대응(#400)의 수용 기준이다. 미완료 항목은 체크하지 않았고, 각 ID 끝의 괄호가 구현 이슈다. 결정과 정책 값은 [ADR 0337-6](../../../../adr/0337-6-pg-circuit-breaker-routing.md)에 있다.

## API

모두 `X-Service-Token` 내부 API다. 응답은 common-module `ApiResponse`. 계약 원본은 PR에서 `contracts/api/payment-service.yaml`이 된다.

| 메서드·경로 | 요청 | 성공 응답 |
|---|---|---|
| `POST /v1/internal/payments` | `orderRef, buyerId(UUID), amount, expiresAt, sellerAmounts[{sellerId, amount}]`. 이전 Core는 항목에 `sellerOrderNumber`와 `commissionRate`(0–1)도 보낸다 | 201·200 `{paymentId, status, pgOrderId, pgProvider, amount, expiresAt}` · 503 `PG_UNAVAILABLE`(PAY-ROUTE-02) |
| `POST /v1/internal/payments/{orderRef}/checkouts` | 없음 | 201 `{pgOrderId, pgProvider, amount, expiresAt}` · 503 `PG_UNAVAILABLE`(PAY-ROUTE-02) |
| `POST /v1/internal/payments/{orderRef}/approval` | `buyerId, paymentKey, pgOrderId(토스 orderId), amount` | 200 `{paymentId, status: APPROVED}` · 202 `{paymentId, status: PENDING}`(헤더 `Location: /v1/internal/payments/{orderRef}`) · 422 `{status: DECLINED, code, message}` |
| `GET /v1/internal/payments/{orderRef}` | 없음 | 200 `{paymentId, status, amount, refundedAmount, pgOrderId, pgProvider, approvedAt}` |
| `GET /v1/internal/pg-routing-blocks` · `PUT`·`DELETE /v1/internal/pg-routing-blocks/{pgProvider}` | 없음 | 200 PG별 새 결제 차단 상태(PAY-ROUTE-05). 모르는 PG 값은 400 `INVALID_REQUEST`. 결정은 [ADR 0337-6](../../../../adr/0337-6-pg-circuit-breaker-routing.md#새-결제-차단-플래그-api-454)에 있다 |

`pgProvider`는 `TOSS`(토스페이먼츠)와 `MOCK_2`(2차 PG. 토스와 같은 API를 흉내 내는 Mock) 중 하나다.

## 데이터 불변식

- [x] **PAY-DATA-01** order_ref는 6–50자이고 결제 1건에 하나다(UNIQUE).
- [x] **PAY-DATA-02** refunded_amount는 0 이상 amount 이하다.
- [x] **PAY-DATA-03** 상태는 CREATED·APPROVING·APPROVED·UNKNOWN·CANCELED·PARTIALLY_REFUNDED·REFUNDED 중 하나다.
- [x] **PAY-DATA-04** `pg_payment_key`는 `(pg_provider, pg_payment_key)` 단위로 UNIQUE다. 같은 키라도 PG가 다르면 저장되고, 같은 PG면 DB가 거절한다. V6가 기존 단일 컬럼 UNIQUE(`payment_pg_payment_key_key`)를 지우고 이 제약으로 바꾸며, 기존 데이터가 있는 상태에서 적용된다. (#452)

## 생성 · 결제창 · 조회

- [x] **PAY-CREATE-01** 새 orderRef로 생성하면 CREATED 결제와 판매자별 금액을 저장하고 첫 pgOrderId `{orderRef}-1`을 준다(201). 한 결제에 같은 판매자는 한 번만 들어간다. 수수료율은 요청에 없으면 `payment.default-commission-rate`(기본 0.1)를 저장한다.
- [x] **PAY-CREATE-02** 같은 orderRef·금액·구매자로 다시 생성하면 기존 결제가 CREATED(만료 전)·APPROVING·UNKNOWN·APPROVED일 때 그 결제를 현재 상태로 돌려준다(200). 동시 요청도 결제 1건이다. (EC 1, 7)
- [x] **PAY-CREATE-03** 같은 orderRef에 금액이나 구매자가 다르면 409 `AMOUNT_CONFLICT`. (EC 8)
- [x] **PAY-CREATE-04** 판매자별 금액 합이 amount와 다르면 400 `SUM_MISMATCH`.
- [x] **PAY-CREATE-05** orderRef 형식이 틀리면 400 `INVALID_ORDER_REF`, expiresAt이 과거면 400 `INVALID_EXPIRES_AT`.
- [x] **PAY-CREATE-06** 기존 결제가 CANCELED·PARTIALLY_REFUNDED·REFUNDED이거나 만료된 CREATED면 409 `PAYMENT_CLOSED`. 다시 사려면 Commerce가 주문을 새로 만든다.
- [x] **PAY-CHECKOUT-01** CREATED이고 만료 전이면 checkout_seq를 올리고 새 pgOrderId를 준다. (EC 9)
- [x] **PAY-CHECKOUT-02** CREATED가 아니거나 만료됐으면 409 `PAYMENT_CLOSED`, 결제가 없으면 404 `NOT_READY`.
- [x] **PAY-QUERY-01** orderRef로 상태·금액·환불액·pgOrderId·승인 시각을 조회한다. 없으면 404.
- [x] **PAY-AUTH-01** 내부 API는 `X-Service-Token`이 없거나 다르면 401.

## 승인

입력은 경로의 orderRef, Commerce가 넘긴 buyerId, 브라우저 값 `{paymentKey, orderId, amount}`다. Commerce는 토스 orderId를 `pgOrderId`로 넘긴다. 결제는 경로의 orderRef로 찾고, pgOrderId의 마지막 `-` 앞부분이 orderRef와 같은지 확인한다(order_ref에도 `-`가 있다). 토스 호출은 DB 트랜잭션 밖에서 한다. 검증 실패가 여럿이면 아래 01→02→03 순서와 01 안의 순서(404 → 400 `ORDER_ID_MISMATCH` → 403 → 400 `AMOUNT_MISMATCH`)로 하나만 돌려준다.

- [x] **PAY-CONFIRM-01** 결제가 없으면 404, pgOrderId가 경로의 orderRef 것이 아니면 400 `ORDER_ID_MISMATCH`(제안), 구매자가 다르면 403 `BUYER_MISMATCH`, 금액이 다르면 400 `AMOUNT_MISMATCH`. 토스를 부르지 않는다. (EC 11, 12)
- [x] **PAY-CONFIRM-02** pgOrderId가 현재 pg_order_id가 아니면 409 `STALE_CHECKOUT`(제안). 토스를 부르지 않는다. (EC 10)
- [x] **PAY-CONFIRM-03** expires_at이 지났으면 409 `PAYMENT_CLOSED`. 토스를 부르지 않는다. (EC 17)
- [x] **PAY-CONFIRM-04** 검증을 통과하면 CREATED→APPROVING으로 바꾸고 pg_payment_key를 저장한 뒤 멱등 키 `confirm-{pg_order_id}`로 토스 승인을 부른다. (EC 23)
- [x] **PAY-CONFIRM-05** 같은 결제에 승인 요청이 동시에 와도 토스 호출은 1번이다. 나머지는 처리 중이면 202, 이미 승인됐으면 200. (EC 13, 14)
- [x] **PAY-CONFIRM-06** 토스가 성공하고 응답의 status=DONE, orderId, totalAmount, paymentKey가 모두 맞으면 한 트랜잭션에서 APPROVED, 승인 분개([LED-APPROVE-01](ledger.md)), `PaymentApproved` 이벤트를 기록한다(200).
- [x] **PAY-CONFIRM-07** 토스는 성공했는데 응답 값이 하나라도 다르면 APPROVED로 바꾸지 않고 전액 취소(멱등 키 `cancel-{pg_order_id}`) 후 CANCELED, 알림(ERROR 로그). 409 `PAYMENT_CLOSED`. 취소 결과가 불명이어도 CANCELED로 두고 거래 대사가 다시 잡는다(감수, EC 25·38).
- [x] **PAY-CONFIRM-08** 토스가 거절하면 CREATED로 돌아가고 422 `DECLINED {code, message}`. 새 결제창으로 다시 승인할 수 있다. (EC 15, 16)
- [x] **PAY-CONFIRM-09** 요청이 토스에 가지 않았으면(연결 실패) CREATED로 돌아가고 503 `PG_UNAVAILABLE`(제안).
- [x] **PAY-CONFIRM-10** 결과를 모르면 같은 멱등 키로 1번 더 부르고, 그래도 모르면 UNKNOWN(첫 조회 10초 뒤, 조회 마감 30분 뒤)으로 두고 202. (EC 21)
- [x] **PAY-CONFIRM-11** 토스 응답을 8초 안에 받지 못하면 202를 먼저 돌려주고 처리는 계속한다. 그동안 결제는 APPROVING이고, 결과가 나오면 PAY-CONFIRM-06–10과 같이 반영한다. 이후 거절되면 CREATED, 승인되면 이벤트가 나간다. (EC 18, 19)
- [x] **PAY-CONFIRM-12** 토스 호출마다 호출 기록(pg_call)을 1행 남긴다.

## PG 응답 분류

- [x] **PAY-PG-01** 연결 타임아웃(3초)·연결 거부, 그리고 우리 설정 문제로 토스가 처리하지 않은 응답(401, 400 `INVALID_API_KEY`, 403 중 `INCORRECT_BASIC_AUTH_FORMAT`·`API_KEY_ACCESS_DENIED`)은 "보내지 않음"이다. 401은 본문 code와 관계없다. 429(호출 제한)는 토스가 처리했는지 알 수 없으므로 "불명"이다. 그래서 결제를 CREATED로 되돌리지 않고 `pg_order_id`를 유지한 채 UNKNOWN으로 두고 조회한다(#398). 시크릿 키가 설정되지 않았으면 서비스는 기동하되 토스를 호출하지 않고 "보내지 않음"으로 돌려준다. 구매자에게 카드 거절로 보이지 않게 한다. 그 밖의 403(카드 거절 등)은 "거절"이다.
- [x] **PAY-PG-02** 그 밖의 4xx는 "거절"이다. 단 408(요청 시간 초과)·`ALREADY_PROCESSED_PAYMENT`·`ALREADY_PROCESSING_REQUEST`·`ALREADY_REFUNDING_PAYMENT`(취소 호출에서 앞선 환불 취소가 진행 중, #401)·`FORBIDDEN_CONSECUTIVE_REQUEST`(연속 요청 제한)·409 `IDEMPOTENT_REQUEST_PROCESSING`(같은 멱등 키 요청이 처리 중)은 "불명"이다. 409는 [토스 멱등 키 문서](https://docs.tosspayments.com/reference/using-api/idempotency-key)가 이전 멱등 요청이 처리 중이니 다시 요청해 응답을 확인하라고 안내한다(2026-11-15 확인).
- [x] **PAY-PG-03** 읽기 타임아웃·응답 중 끊김·5xx·분류하지 못한 예외는 "불명"이다(애매하면 불명).
- [x] **PAY-PG-04** 승인·조회·취소 모두 Basic 인증과 `Idempotency-Key`(승인·취소)를 보내고, 읽기 타임아웃은 60초다.

PAY-PG-01–04는 2차 PG(`MOCK_2`)에도 같은 규칙으로 적용한다. MOCK_2는 토스와 같은 API·오류 코드를 쓰고, 설정 키 `payment.pg.mock2.base-url`·`secret-key`만 다르다. PG별 매개변수화 테스트로 확인했다(#452).

## PG 라우팅

새 결제(생성·checkout)만 PG를 고른다. 이미 PG가 정해진 결제의 이후 호출은 저장된 PG로만 간다. 토스 결제창에서 인증한 결제를 다른 PG로 옮기지 않는다. 서킷에 막힌 승인은 결제창을 비우므로, 구매자가 결제창을 다시 열 때 새 결제창으로 PG를 다시 고른다(아래 "막힌 승인의 흐름").

- [x] **PAY-ROUTE-01** 결제 생성과 checkout은 우선순위(`payment.pg.routing.order`, 기본 TOSS → MOCK_2)대로 **서킷이 CLOSED이고 새 결제 차단 플래그(PAY-ROUTE-05)가 꺼진** 첫 PG를 골라 `pg_provider`에 저장한다. HALF_OPEN·OPEN인 PG는 고르지 않는다. checkout은 PAY-ROUTE-06으로 다시 고를 수 있는 결제만 PG를 바꾸고, PG 변경은 `checkout_seq`·`pg_order_id` 회차 증가와 같은 UPDATE에서 한다. (#454)
- [x] **PAY-ROUTE-02** PG를 골라야 하는데(새 orderRef의 결제 생성, PAY-ROUTE-06으로 다시 고를 수 있는 결제의 checkout) 고를 PG가 없으면 503 `PG_UNAVAILABLE`이고 결제 행을 만들거나 바꾸지 않는다(`checkout_seq`·`pg_order_id`·`pg_provider`·`updated_at` 그대로). 같은 orderRef의 재요청은 PG를 고르지 않고 PAY-CREATE-02·03·06대로 응답한다. 다시 고를 수 없는 결제의 checkout은 저장된 PG의 서킷·차단 플래그와 관계없이 저장된 PG로 결제창을 연다(201). (#454)
- [x] **PAY-ROUTE-03** 승인·결과 불명 조회·승인 응답 불일치 취소·고객 환불·시스템 보상의 PG 호출은 그 결제의 `pg_provider`가 가리키는 PG로만 보낸다. 모르는 값이거나 설정되지 않은 PG면 어느 PG도 부르지 않으며, 토스를 기본값으로 쓰지 않는다. 승인과 승인 응답 불일치 취소는 상태를 바꾸기 전에 실패한다. 결과 불명 조회·고객 환불·시스템 보상은 PG를 부르는 지점만 보내지 못한 시도로 보고 기존 재시도·사람 확인 알림·마감 정지 규칙을 따른다. PG가 필요 없는 처리(결제 막기, NO_CHARGE, 검증 실패 FAILED)는 그대로 하고, 보내지 못한 시도를 근거로 승인·환불을 확정하거나 원장에 기록하지 않는다. (#452)
- [x] **PAY-ROUTE-04** 결제 생성(201·200)·checkout(201)·조회(200) 응답에 `pgProvider`(`TOSS`·`MOCK_2`, null 없음)가 있고, 값은 응답을 만든 시점의 DB `pg_provider`와 같다. 동시 생성의 응답도 모두 DB 값과 같다. (#452, #454)
  - [x] 생성·checkout·조회 응답에 저장된 PG를 반환한다. (#452)
  - [x] PG 재선택과 동시 생성 경로에서 응답과 저장값이 같은지 확인한다. (#454)
- [x] **PAY-ROUTE-05** 내부 API(`X-Service-Token`)로 PG별 새 결제 차단 플래그를 조회(`GET /v1/internal/pg-routing-blocks`)하고 켜고(`PUT …/{pgProvider}`) 끈다(`DELETE …/{pgProvider}`). 켜기·끄기는 멱등이다. 플래그는 Payment DB(V7)에 있어 모든 인스턴스에 적용되고 재시작해도 남는다. 켜진 PG는 PAY-ROUTE-01에서 고르지 않지만, 이미 그 PG로 정해진 결제의 승인·조회·취소·환불·보상은 막지 않는다. 토큰이 없거나 다르면 401, 모르는 PG 값은 400 `INVALID_REQUEST`. (#454)
- [x] **PAY-ROUTE-06** checkout에서 PG를 다시 고를 수 있는지는 그 결제의 CONFIRM `pg_call` 행 전체로 판단한다. 아래 표에서 "아니오"인 행이 하나라도 있으면 저장된 PG를 유지한다. 기준은 `PgCallRepository.cancelMayHaveLanded`와 같다(PG에 닿았을 수 있으면 바꾸지 않는다). 호출 전에 UNKNOWN으로 먼저 기록하므로 승인이 진행 중인 결제도 바꾸지 않는다. PG 변경은 `pg_order_id` 회차 증가와 같은 조건부 UPDATE에서 하며(판정 조건을 WHERE에 포함), 재선택과 승인 시작이 경합해도 CONFIRM을 보낸 PG와 그 시점 결제 행의 `pg_provider`가 같다. (#454)

| CONFIRM `pg_call` | 다시 고를 수 있나 | 이유 |
|---|---|---|
| 없음 | 예 | PG에 승인을 보낸 적이 없다 |
| NOT_SENT, `http_status` NULL | 예 | 서킷 차단·연결 실패. PG에 닿지 않았다 |
| DECLINED | 예 | PG가 거절해 돈이 나가지 않았다. 거절 때 결제창을 비웠고 새 `pg_order_id`로 다시 시작하므로 다른 PG로 바꿔도 이중 청구 위험이 없다 |
| NOT_SENT, `http_status` 있음(401 등) | 아니오 | PG가 응답했다. 처리되지 않았다는 보장이 없다 |
| UNKNOWN | 아니오 | PG에 닿았을 수 있다(진행 중 포함) |
| SUCCESS | 아니오 | PG가 승인했다 |

### 막힌 승인의 흐름

토스 결제창에서 인증한 결제의 승인이 서킷에 막히면 다음 순서로 처리된다. 지금의 "보내지 않음" 처리(PAY-CONFIRM-09)와 Commerce의 기존 거절 경로를 그대로 쓴다.

1. Payment는 PG를 부르지 않고 CONFIRM `pg_call`을 NOT_SENT(`http_status` NULL)로 남긴 뒤 `revertToCreated`로 결제를 CREATED로 되돌리고 `pg_order_id`를 비운다. 503 `PG_UNAVAILABLE`로 답한다.
2. Commerce는 503을 재전달 대상으로 기록한다. 다음 전달에서 결제를 조회해 "CREATED인데 `pgOrderId`가 요청과 다름"을 보고 거절로 처리한다(`PaymentRelayDispatcher`의 승인 분기). 주문은 결제 대기(PENDING_PAYMENT)로 돌아간다.
3. 구매자가 결제창을 다시 열면 checkout이 PAY-ROUTE-06(NOT_SENT·`http_status` NULL → 예)과 PAY-ROUTE-01로 PG를 다시 고른다. 토스 서킷이 OPEN이면 MOCK_2다.
4. 토스 쪽 인증은 승인되지 않은 채 만료되고 돈은 나가지 않는다.

## PG 서킷 브레이커

서킷은 PG마다 하나이고(`pgToss`, `pgMock2`), PG 어댑터의 공통 호출 지점에서 승인·조회·취소를 함께 센다. 서킷 상태는 인스턴스(파드)마다 메모리에 따로 있다. 정책 값과 근거는 [ADR 0337-6](../../../../adr/0337-6-pg-circuit-breaker-routing.md)에 있다.

- [x] **PAY-CB-01** 호출 결과는 "이 PG가 지금 건강한가"로 센다. "보내지 않음"은 항상 실패, "불명"은 HTTP 상태가 없거나 5xx·408·429일 때만 실패, 그 밖의 결과(거절, 성공, 나머지 불명)는 성공이다. 이 판정은 PAY-PG-01–03의 돈 분류를 바꾸지 않는다. 느린 호출 기준을 넘긴 호출은 느린 호출로 따로 센다. 운영 빈의 `pgToss`·`pgMock2`에 같은 판정이 붙는다. (#453)
- [x] **PAY-CB-02** 서킷이 호출을 허가하지 않으면(OPEN, HALF_OPEN 허용 수 초과) PG를 부르지 않고 "보내지 않음"(HTTP 상태 없음)을 돌려준다. 승인은 PAY-CONFIRM-09대로 CREATED로 되돌리고 결제창을 비운 뒤 503 `PG_UNAVAILABLE`이다. (#453)
- [x] **PAY-CB-03** 상태는 CLOSED → OPEN(실패율 또는 느린 호출 비율이 기준 이상), OPEN → HALF_OPEN(대기 시간 뒤 호출이 없어도 자동), HALF_OPEN → CLOSED(시험 호출이 기준 아래), HALF_OPEN → OPEN(시험 호출이 기준 이상이거나 HALF_OPEN 최대 대기 초과)으로만 바뀐다. 연속으로 다시 OPEN이 될 때마다 대기 시간이 2배로 늘고 최대값을 넘지 않는다(30초, 60초, …, 5분). (#453)
- [x] **PAY-CB-04** HALF_OPEN일 때만 그 PG에 시험 조회를 서킷을 거쳐 주기적으로 보낸다. 없는 주문번호로 결제 조회를 부르고, 404 응답은 성공으로 센다. 시험 조회는 전용 읽기 타임아웃을 쓰고 PAY-PG-04의 60초는 바꾸지 않는다. CLOSED·OPEN에서는 보내지 않는다. (#453)
- [x] **PAY-CB-05** 서킷 정책 값(창 종류·크기, 최소 호출 수, 실패율, 느린 호출 기준·비율, OPEN 대기·증가 배수·최대값, HALF_OPEN 허용 수·최대 대기, 자동 전환)과 시험 조회 간격·타임아웃, PG 우선순위는 설정에서 읽는다. 코드에 숫자를 쓰지 않는다. 운영 설정에서 읽은 `pgToss`·`pgMock2`의 값이 ADR 0337-6의 표와 같다. (#453)
- [x] **PAY-CB-06** 상태가 바뀔 때마다 PG 이름과 이전·다음 상태를 로그로 남기고, PG별(`name` 태그) 서킷 지표 `resilience4j.circuitbreaker.state`·`failure.rate`·`slow.call.rate`·`calls`·`not.permitted.calls`를 지표 수집 경로에 낸다. 서킷 헬스 인디케이터는 켜지 않는다. (#453)
- [x] **PAY-CB-07** 결과 불명 조회기, 고객 환불·시스템 보상의 재처리, 그리고 환불 요청 접수 직후의 최초 실행(`RefundRequestListener`가 접수 커밋 뒤 `RefundIntakeService.execute`로 고객 환불·시스템 보상 실행기를 바로 부르는 경로)은 건마다 그 결제 PG의 서킷 허가를 **마감 검사와 선점보다 먼저** 확인한다. 허가가 없으면(OPEN, HALF_OPEN 허용 수 초과) 그 건은 이번에 아무것도 바꾸지 않는다. `attempt_count`·`next_check_at`·`next_attempt_at`·`pg_call`이 그대로이고 HTTP 호출은 0건이다. 접수한 환불은 `next_attempt_at`이 접수 시각이라, 최초 실행에서 건너뛴 건은 다음 재처리 주기가 집는다. 회복 뒤 원래 PG로 이어서 처리한다. 장애 중에 조회 마감이 지난 UNKNOWN 결제는 회복 뒤 기존 `claimCheck`로 마지막 조회를 1번 받고, 그 조회도 불명이면 PAY-RECOVER-04대로 조회를 멈추고 ERROR 로그를 남긴다. 허가의 수명과 경로별 처리는 아래와 같다. (#453)
  - 선점 전에 받은 허가는 그 건의 **첫 PG 호출**에 정확히 한 번 쓰고(첫 호출에서 다시 받지 않는다) 그 결과를 서킷에 기록한다.
  - 같은 주기의 **추가 PG 호출**은 각각 일반 경로로 허가를 받고 결과를 기록한다. 허가가 없을 때의 처리는 경로마다 다르다.
    - 고객 환불 결과 불명 복구(`TossUserRefundExecutor.recover`, 조회 뒤 취소)와 시스템 보상(`SystemCompensationExecutor`, 조회 뒤 취소·취소 뒤 조회, `refundApproved`): 그 호출은 "보내지 않음"(HTTP 상태 없음)이 되고, 환불·보상의 기존 "보내지 않음" 재시도 규칙대로 다음 재처리 주기에 이어서 처리한다.
    - 승인 응답 불일치 보상 취소(`PaymentOutcomeService.compensate`, 결과 불명 조회 뒤 또는 승인 처리 중): 이 경로는 취소 전에 결제를 CANCELED로 선점하고 취소 실패를 자동 재시도하지 않는다. 처리는 취소 대상 키에 따라 나뉜다.
      - **취소 대상 키가 결제에 저장된 `pg_payment_key`와 같을 때**(응답 키가 저장 키와 같거나 응답에 키가 없음. 재조회로 같은 대상을 다시 찾을 수 있다): **CANCELED 선점 전에** 취소 호출 허가를 받는다. 허가가 없으면 결제 상태와 `pg_call`을 바꾸지 않고 PG를 부르지 않은 채 WARN 로그를 남기고 반환한다. 결과 불명 조회 경로(UNKNOWN)는 다음 조회 주기에 다시 DONE·불일치를 보고 보상 취소를 재시도한다. 승인 경로(APPROVING)는 결제가 APPROVING으로 남아 승인 API가 200 APPROVED가 아니라 202 처리 중으로 답하고, 기존 정체 스위퍼(3분, PAY-RECOVER-01) → UNKNOWN → 조회 → 보상 취소로 이어진다. 허가를 받고 취소를 보냈는데 결과가 성공이 아니면(응답 있는 "보내지 않음", 불명) 기존 동작(CANCELED 유지, ERROR 로그, 사람이 확인)을 그대로 둔다(PAY-CONFIRM-07).
      - **취소 대상 키가 저장 키와 다를 때**(승인 응답의 paymentKey가 요청 때 저장한 키와 다름): 복구 조회는 저장 키로만 하므로 미루면 취소 대상을 잃는다. 그래서 미루지 않고 기존 동작대로 CANCELED로 선점한 뒤 취소를 시도한다(허가가 없으면 그 호출은 "보내지 않음"). 성공이 아니면 기존 `[사람 확인 필요]` ERROR 로그에 실제 취소 대상 키(응답 키)와 저장 키를 함께 남기고 사람이 복구한다. 새 저장 컬럼은 만들지 않는다. 승인 API는 기존 규칙 그대로 409 `PAYMENT_CLOSED`로 답하고(PAY-CONFIRM-07), 8초가 지나 이미 202로 답했으면 조회에서 CANCELED가 보인다. 결과 불명 조회 경로는 응답이 없고 결제가 CANCELED로 끝난다.
  - 선점 실패(0행)를 포함해 PG를 부르지 않고 끝나는 **모든 종료 경로**(0원 환불, 검증 실패, 마감으로 멈춤, 상태가 이미 바뀜, 예외 등)에서 쓰지 않은 허가를 반환한다. 그래서 HALF_OPEN 허용 수를 이중으로 쓰거나 새지 않는다.
  - 테스트로 확인한다: 다중 호출 경로와 무호출 경로 각각에서 HALF_OPEN 허용 수가 정확하고 누수가 없다. 보상 취소에서 허가가 없으면 결제 상태·`pg_call`이 그대로이고 PG 호출이 0건이며, 다음 주기에 허가가 있으면 취소 1건이 나가고 CANCELED가 된다. 승인 경로에서는 APPROVING이 유지된다. 취소 대상 키가 저장 키와 다르면 허가가 없어도 미루지 않고 CANCELED가 되며, ERROR 로그에 두 키가 모두 있고 PG 취소 호출은 0건(서킷 차단)이다.

## 결과 불명 복구 · 만료

- [x] **PAY-RECOVER-01** APPROVING이 3분 넘게 남아 있으면 UNKNOWN으로 옮겨 조회 대상에 넣는다. (EC 22)
- [x] **PAY-RECOVER-02** UNKNOWN 결제를 저장된 paymentKey로 조회한다. DONE이면 PAY-CONFIRM-06과 같은 처리를 한다. 주문이 이미 닫혔어도 같다. (EC 21, 37)
- [x] **PAY-RECOVER-03** 조회 결과가 ABORTED·EXPIRED면 CREATED, CANCELED(전액 취소)면 CANCELED, 그 밖이면 UNKNOWN을 유지하고 10초·30초·1분·5분 간격으로 다시 조회한다.
- [x] **PAY-RECOVER-04** 조회 마감이 지나면 조회를 멈추고 알림(ERROR 로그)을 남긴다. 이후는 거래 대사가 맡는다.
- [x] **PAY-EXPIRE-01** 만료 시각이 지난 CREATED 결제는 CANCELED가 된다. 승인과 동시에 일어나도 한쪽만 반영된다. (EC 31, 35)
- [x] **PAY-RECOVER-05** 여러 인스턴스가 같은 결제를 동시에 처리해도 상태 변경·분개·이벤트는 1번이다.
- [x] **PAY-RECOVER-06** 불명이 된 지 12분을 넘긴 UNKNOWN 결제 수를 `shoppinglive.payment.unresolved.count{kind=payment_unknown}` 지표로 낸다. 확정되면 빠진다. 알림 규칙은 Infra #64가 맡는다(#387).

## 결과 이벤트

- [x] **PAY-EVENT-01** `PaymentApproved {paymentId, orderRef, amount, approvedAt}`를 `payment.execution.results.v1`(2026-11-21 점 표기로 변경, #385)에 orderRef 키로 보낸다. 상태 변경과 같은 트랜잭션에서 outbox에 쓴다. 발행 전 재시작 뒤 발행(EC 30)은 common-module `OutboxTransactionIntegrationTest`가 검증한다.
- [x] **PAY-EVENT-02** 이벤트 계약 YAML에 예시가 있고, 실제 발행 객체로 만든 표본이 계약 검사를 통과한다.

## 범위 밖

토스 호출 동시 실행 수 제한(벌크헤드)·웹훅, 주문 만료와 재고 반환(Commerce). PG 장애 대응에서는 서킷 상태의 인스턴스 간 공유, Frontend 결제창 PG 분기, 결과 불명 조회 간격·마감 값 변경과 거래 대사가 범위 밖이다([ADR 0337-6](../../../../adr/0337-6-pg-circuit-breaker-routing.md)의 알려진 한계).
