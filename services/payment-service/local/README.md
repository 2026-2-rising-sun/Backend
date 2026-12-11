# Payment 로컬 수동 검증

Payment를 로컬에서 띄우고 내부 API로 결제 생성 → 결제창 → 승인을 직접 돌려 보는 도구다. 자동 테스트를 대신하지 않는다. 모드 A는 가짜 토스(WireMock, local 프로필 기본)로 실패 경로를, 모드 B는 실제 토스 테스트 키(`toss-real` 프로필)로 결제창부터 승인까지를 본다.

| 파일 | 용도 |
|---|---|
| `payment.http` | IntelliJ HTTP Client 요청(생성·조회·결제창·승인). 위쪽 변수만 바꿔 시나리오를 돌린다 |
| 가짜 토스 | Infra/local의 `toss-mock`(localhost:59080). 응답 정의는 Infra `local/mocks/toss/mappings`에 있다. `paymentKey` 접두어(`pk-<시나리오>` 또는 `pk-<시나리오>-<아무값>`)로 거절·지연·5xx·금액 불일치를 고르고, 그 밖의 키는 요청 값 그대로 승인한다. 응답의 paymentKey·orderId·금액은 요청 값을 따른다 |
| `toss-sandbox/` | 실제 토스 결제창 페이지. `serve.sh`가 `.env`의 클라이언트 키로 띄운다 |

명령은 저장소 루트에서 실행한다.

## 준비

1. Infra 저장소에서 로컬 스택을 띄운다. Postgres 5432(`shoppinglive-postgres`), Kafka 29092, 가짜 토스 `toss-mock`(localhost:59080)이 함께 뜬다. 자세한 내용은 [Infra local README](https://github.com/2026-2-rising-sun/Infra/blob/main/local/README.md)에 있다. payment DB가 없으면 그 문서의 "서비스별 DB 생성"대로 만든다. `down -v`는 다른 서비스 데이터까지 지우므로 쓰지 않는다.

   ```bash
   docker compose --env-file local/.env -f local/docker-compose.yml up -d   # Infra 저장소 루트에서
   ```

   미들웨어는 Infra Compose 하나로 실행한다. 이전 Backend 격리 스택을 사용했다면 앱을 중지하고 DB·Kafka 연결값을 Infra 기준으로 바꾼다. 이전 볼륨의 데이터는 자동 이전하지 않는다.
2. `cp services/payment-service/.env.example services/payment-service/.env` 후 `PAYMENT_DB_PASSWORD`를 Infra `local/.env`의 `POSTGRES_PASSWORD`와 같게 쓴다(다르면 `password authentication failed`). 모드 B는 토스 키도 채운다. `.env`는 커밋하지 않는다.
3. 앱을 띄운다. 프로필이 토스 대상을 정한다. local 프로필이 `.env`를 읽는다.

   | 모드 | 프로필 | 토스 |
   |---|---|---|
   | A | `local` | 가짜 토스(localhost:59080) |
   | B | `local,toss-real` | 실제 토스 테스트 환경(`.env`의 `PAYMENT_TOSS_SECRET_KEY`) |

   **IntelliJ:** Run → Edit Configurations → `+` → Spring Boot. Main class `com.shoppinglive.payment.PaymentServiceApplication`, JDK 21, **Active profiles**에 위 표의 값을 넣는다. 모드마다 설정을 하나씩 만들어 두면 편하다. 환경 변수는 비워 둔다(`.env`를 앱이 직접 읽는다).

   **터미널:**

   ```bash
   ./gradlew :services:payment-service:bootRun --args='--spring.profiles.active=local'            # 모드 A
   ./gradlew :services:payment-service:bootRun --args='--spring.profiles.active=local,toss-real'  # 모드 B
   ```

   기동 로그의 `The following 2 profiles are active: "local", "toss-real"`(모드 B) 또는 `"local"`(모드 A)로 확인한다. 모드를 바꾸면 앱을 다시 띄운다.

## 모드 A: 가짜 토스

local 프로필 기본값이라 따로 켤 것이 없다. Infra/local의 `toss-mock`이 떠 있어야 하고, 꺼져 있으면 승인은 503 `PG_UNAVAILABLE`이다.

이 절의 가짜 토스 동작은 [Infra #122](https://github.com/2026-2-rising-sun/Infra/issues/122)(PR [Infra #123](https://github.com/2026-2-rising-sun/Infra/pull/123))가 머지된 뒤를 기준으로 한다. 머지 전 Infra `toss-mock`은 옛 고정 키·orderId 기준이라 아래 표와 다르다.

`payment.http`의 `@ref`·`@pgOrderId`·`@paymentKey` 등을 표대로 바꿔 요청을 보낸다. 기본값(`@pgOrderId = {{ref}}-1`, 금액 30000, 구매자 `@buyer`)과 다른 값만 적었다. 시나리오는 `paymentKey`가 `pk-<시나리오>-<uuid>`(예: `pk-ok-3f2a9c1e`)인지로 고른다. 가짜 토스가 요청한 orderId·금액을 그대로 돌려주므로 `@ref`는 아무 새 값이면 된다.

Payment DB는 `paymentKey`가 유일해야 하므로(`uq_payment_pg_provider_key`) `pk-ok`·`local-any-key`(`payment.http` 기본값) 같은 고정 키는 한 번 쓰면 다시 쓰지 못하고, 두 번째부터 가짜 토스에 닿기 전에 400으로 거절된다. 키는 승인을 시작할 때 저장되고 거절·미전송으로 CREATED로 되돌아가도 지워지지 않는다(검증에 걸린 요청은 저장 전이라 괜찮다). 일반 승인은 `@paymentKey = local-<uuid>`로 매번 바꾸고, 시나리오는 키 뒤에 새 값을 붙인다. 표의 `pk-ok` 등은 접두어이며 `@paymentKey`에는 `pk-ok-<uuid>`처럼 쓴다.

| 시나리오 | 순서 (`payment.http` 번호) | 기대 |
|---|---|---|
| S1 정상·멱등 | 새 `@ref`, `@paymentKey = pk-ok-<uuid>`: 1 → 4 → 4 | 201 → 200 APPROVED 두 번. `pg_call` 1행, 분개 1건 |
| S2 거절 → 새 결제창 | 새 `@ref`, `pk-decline-<uuid>`: 1 → 4 → 4 → 3 → `@pgOrderId = {{ref}}-2`, `@paymentKey = pk-retry-<uuid>`: 4 | 422 DECLINED → 409 STALE_CHECKOUT → 201 `-2` → 200 APPROVED |
| S3 토스 지연 | 새 `@ref`, `pk-slow-<uuid>`: 1 → 4 → 몇 초 뒤 2 | 약 8초에 202 PENDING → APPROVED (가짜 토스가 12초 늦게 답한다) |
| S4 결과 불명 | 새 `@ref`, `pk-5xx-<uuid>`: 1 → 4 → 15초쯤 뒤 2 | 202 → UNKNOWN에서 조회로 APPROVED. `pg_call` CONFIRM 2행(5xx는 결과 불명이라 같은 멱등 키로 한 번 더 보낸다)·QUERY 1행 |
| S5 응답 불일치 | 새 `@ref`, `pk-mismatch-<uuid>`: 1 → 4 | 409 PAYMENT_CLOSED → CANCELED. `pg_call` CONFIRM·CANCEL, 분개 없음 |
| S6 검증은 토스 전에 | 새 `@ref`, `pk-ok-<uuid>`: 1 → 4를 세 번 (`@pgOrderId = OTHER-1` / `@amount = 1` / `@approveBuyer = 00000000-0000-4000-8000-000000000000`), 마지막에 토큰 없는 5 | 400 ORDER_ID_MISMATCH · 400 AMOUNT_MISMATCH · 403 BUYER_MISMATCH · 401. `pg_call` 0행 |
| S7 만료 | 새 `@ref`, 1번 스크립트의 `minutes = 1`: 1 → 2분 뒤 2 → 3 | CANCELED → 409 PAYMENT_CLOSED (만료 검사는 1분 간격) |

S4의 `pk-5xx`는 승인에 500을 주지만 가짜 토스는 요청한 orderId·금액을 DONE으로 저장하고, 이후 조회는 그 저장 상태를 돌려준다. S5의 `pk-mismatch`는 승인 응답·저장 상태의 금액이 1이다. 이 시나리오 값은 [Infra #122](https://github.com/2026-2-rising-sun/Infra/issues/122) 기준이다.

같은 시나리오를 다시 하려면 아래 초기화 SQL을 실행한다.

## 모드 B: 실제 토스 테스트 키

앱을 프로필 `local,toss-real`로 다시 띄운다(위 3). 키는 토스 개발자센터 > API 키 > **API 개별 연동 키**의 한 쌍을 `.env`에 넣는다. 시크릿 키 `PAYMENT_TOSS_SECRET_KEY`는 `test_sk_`, 결제창 키 `PAYMENT_TOSS_CLIENT_KEY`는 같은 쌍의 `test_ck_`다. 결제위젯 키(`test_gck_`·`test_gsk_`)는 이 결제창에서 쓰지 못한다.

1. `payment.http`에서 아직 쓰지 않은 `@ref`(예: `OD-LOCAL-REAL`)로 1(결제 생성)을 보낸다 → 201. 생성 전에 승인하면 404다.
2. 결제창 페이지를 띄운다. 웹 서버라 계속 떠 있으므로 별도 터미널에서 실행하고 Ctrl+C로 끈다. 스크립트 위치 기준으로 `.env`를 읽어 어느 폴더에서 실행해도 된다.

   ```bash
   services/payment-service/local/toss-sandbox/serve.sh
   ```

   `http://localhost:8095/checkout.html?orderId=OD-LOCAL-REAL-1`을 열어 테스트 카드로 결제한다(금액 30000 = `@total`).
3. 성공 페이지가 보여 주는 네 줄(`@ref`·`@pgOrderId`·`@paymentKey`·`@amount`)을 `payment.http` 위쪽 변수에 붙여 넣고 10분 안에 4(승인)를 보낸다 → 200 APPROVED.
4. 실제 토스로 갔는지 확인한다. 토스 개발자센터 결제 내역에 주문번호가 **완료**로 보이고, 가짜 토스 기록에는 없어야 한다(`curl -s localhost:59080/__admin/requests | grep -c OD-LOCAL-REAL` → 0). 가짜 토스에 남았다면 프로필이 `local`만 켜진 것이다.
5. 4를 다시 보낸다 → 200 APPROVED, `pg_call` 행이 늘지 않는다.
6. 3(결제창 다시 열기)을 보낸다 → 409(이미 승인).

취소·환불 API는 1차 범위 밖이다. 테스트 결제 취소는 개발자센터에서 한다.

## 자주 걸리는 함정

- 시크릿 키를 결제위젯 키(`test_gsk_`)로 넣으면 토스가 키 오류로 답한다. API 개별 연동 키의 `test_sk_`를 쓴다.
- 결제 생성(1) 전에 승인(4)을 보내면 404다.
- 이미 승인한 `@ref`로 다시 하면 1은 200(기존 결제)이고 결제창·승인이 되지 않는다. 매번 새 `@ref`를 쓴다.
- 프로필을 `local`만 켜고 실제 결제창에서 받은 paymentKey로 승인하면, 가짜 토스가 승인해 200이 나오지만 토스에는 승인되지 않은 채 남는다. 모드 B는 `local,toss-real`이다.
- Infra `local/.env`의 `POSTGRES_MULTIPLE_DATABASES`가 예전 목록이면 새 볼륨에 payment DB가 생기지 않는다(`database "payment" does not exist`). Infra `local/.env.example`의 목록으로 바꾼다.
- 예전 `.env`에 `PAYMENT_TOSS_BASE_URL=http://localhost:18080`이 남아 있으면 `toss-real`에서 그 주소로 가 모든 호출이 NotSent(503)다. 그 줄을 지운다. local 프로필에서는 읽지 않는다.
- 결제창을 다시 열거나(3) 토스 호출이 NotSent로 끝난 뒤에는 `pgOrderId` 회차가 바뀐다. 이전 결제창에서 받은 인증은 쓰지 못하고, 새 회차로 결제창을 다시 연다.
- 시나리오 키는 접두어로 고르고(`pk-ok`, `pk-ok-<uuid>`), 응답의 paymentKey·orderId·금액은 요청 값을 따른다. 그래서 결제창 회차가 바뀌어도 응답 불일치가 되지 않는다. 금액만 `pk-mismatch`에서 1로 고정이다.
- `pk-ok`·`local-any-key`처럼 고정 키는 승인을 시작하면 `uq_payment_pg_provider_key` 때문에 다시 쓰지 못한다(400). 매번 새 값을 쓴다: 일반 승인은 `local-<uuid>`, 시나리오는 `pk-<시나리오>-<uuid>`.
- `pk-5xx` 결제의 조회는 이 가짜 토스가 받은 승인 요청의 저장 상태를 읽는다. 승인 요청 없이 조회하거나 가짜 토스 재시작·만료(3600초) 뒤에 조회하면 404다.
- 결제창 인증 후 승인은 제한 시간(토스 문서 기준 10분) 안에 보낸다.

## DB 확인·초기화

```bash
docker exec -it shoppinglive-postgres psql -U <POSTGRES_USER> -d payment
```

```sql
-- 결제·토스 호출·분개 (<ref> 자리에 `@ref` 값)
SELECT id, status, pg_order_id, checkout_seq, pg_payment_key, pg_status, next_check_at FROM payment WHERE order_ref = '<ref>';
SELECT kind, idempotency_key, outcome, http_status, result_code FROM pg_call
 WHERE payment_id = (SELECT id FROM payment WHERE order_ref = '<ref>') ORDER BY id;
SELECT j.id, e.account, e.debit, e.credit, e.seller_id FROM ledger_journal j JOIN ledger_entry e ON e.journal_id = j.id
 WHERE j.ref_id = (SELECT id FROM payment WHERE order_ref = '<ref>')::text ORDER BY e.id;
-- 차변 합 = 대변 합
SELECT sum(debit), sum(credit) FROM ledger_entry;
-- 초기화(로컬 payment DB 전용)
TRUNCATE payment, payment_seller_amount, pg_call, ledger_journal, ledger_entry, event_outbox RESTART IDENTITY CASCADE;
```

가짜 토스 요청 기록은 `curl -X DELETE localhost:59080/__admin/requests`로 지운다.

## 실제 토스 분류 확인 테스트(선택 실행)

브라우저 없이 실제 토스(`https://api.tosspayments.com`) 응답이 `TossPaymentsClient` 분류와 맞는지 본다. `toss-sandbox` 태그라 `test`·`check`·CI에서는 돌지 않는다.

```bash
(set -a; . services/payment-service/.env; set +a; ./gradlew :services:payment-service:tossSandboxTest)
```

- 틀린 시크릿 키 승인 → NotSent, HTTP 401 (키 없이도 실행된다)
- 테스트 시크릿 키 + 없는 paymentKey 승인 → Declined
- 테스트 시크릿 키 + 없는 paymentKey 조회 → Declined

`PAYMENT_TOSS_SECRET_KEY`가 `test_sk_`로 시작하지 않으면 뒤의 두 테스트는 스킵되고, 스킵이 있으면 작업이 실패한다. 키 없이 첫 테스트만 보려면 `--tests '*TossSandboxTest.wrongSecretKey*'`를 붙인다. 실제 토스 code·message는 테스트 출력에 찍힌다.
