# CommerceCore 결제창 응답에 결제 PG(pgProvider) 전달 (#455)

Payment가 결제 생성·재오픈 시 고른 PG(`pgProvider`)를 CommerceCore가 저장하고 `RelayPaymentState`로 그대로 전달하며, 재오픈 시 Payment의 `503 PG_UNAVAILABLE`을 409로 바꾸지 않고 503으로 전달하도록 구현했다. Core는 PG를 고르지 않고 허용된 값(`TOSS`, `MOCK_2`)만 검증해 중계한다([ADR 0337-6](../adr/0337-6-pg-circuit-breaker-routing.md), [#455](https://github.com/2026-2-rising-sun/Backend/issues/455), 상위 [#400](https://github.com/2026-2-rising-sun/Backend/issues/400)).

## 변경

| 대상 | 내용 |
|---|---|
| `PaymentRelayContract` | `Created`, `Checkout`, `Lookup` 레코드에 `pgProvider` 추가 및 허용값(`TOSS`, `MOCK_2`) 검사(`isKnownPgProvider`) 추가 |
| `V120__order_payment_relay_pg_provider.sql` | `order_payment_relay.pg_provider VARCHAR(32)` 추가. `pg_order_id IS NOT NULL`인 기존 행만 `TOSS`로 백필하고 미준비·거절 행(`pg_order_id IS NULL`)은 `NULL` 유지. 허용 PG(`TOSS`, `MOCK_2`) CHECK 제약 추가(짝 CHECK는 expand→contract 정책에 따라 후속 contract 마이그레이션으로 이연) |
| `OrderPaymentRelay` · `PaymentRelayStore` | `pg_order_id`를 갱신하는 세 UPDATE(`bindPreparedPayment`, `updatePgOrderId`, `closeDeclinedCheckout`)가 각각 단일 SQL UPDATE에서 `pg_provider`를 함께 저장·교체·비움 |
| `PaymentRelayService` · `PaymentRelayDispatcher` | `PaymentState`에 `pgProvider` 포함. 생성·결제창·조회(승인 전·후 모두) 응답에서 `pgProvider` 누락·미허용 값이면 기존 데이터 불변으로 거부. 이미 준비된 결제의 재오픈에서 Payment `503 PG_UNAVAILABLE`은 `PgUnavailableException`으로 전달하고, 첫 결제창 생성의 503은 기존처럼 재전달(`UNKNOWN`) 기록 유지 |
| `PgUnavailableException` · `CommerceCoreExceptionHandler` | `common-module` 변경 없이 `CommerceCoreExceptionHandler`(`@Order(HIGHEST_PRECEDENCE)`)에서 503과 `{"success":false,"data":null,"error":{"code":"PG_UNAVAILABLE","message":"지금 결제를 받을 수 있는 PG가 없습니다.","requestId":"..."}}` 응답 반환 |
| [주문 개요](../design-docs/services/commercecore/order/overview.md) · [주문 ERD](../design-docs/services/commercecore/order/erd.md) | `order_payment_relay.pg_provider`(V120), 단일 UPDATE 갱신·비움, checkout 503 `PG_UNAVAILABLE` 전달 반영 |

## 검증

로컬 macOS, 격리 PostgreSQL 16(`127.0.0.1:55455/commercecore_test`)과 격리 Kafka 4.0.0(`127.0.0.1:59092`), 이 worktree의 `.venv-api`에서 실행했다.

- **Red 확인(`1490efce`)**: `OrderPaymentRelayPgProviderMigrationPostgresTest`(1건)와 `PaymentRelayPgProviderPostgresTest`(22건) 모두 컴파일 오류 없이 단언 실패(`AssertionFailedError`/`AssertionError`)로 실패 확인. 이후 Green 커밋에서 테스트 파일 diff 0줄 유지.
- **Green + 문서 최종 검증**:
  - `scripts/check.sh --base origin/docs/#400-pg-failover-spec --external`: 종료 코드 0, 스킵 0건
    - `docs`, `api-docs`, `design-docs`, `events`, `event-samples`: 모두 통과
    - `:services:commercecore-service:test`: 173건 통과, 실패 0, 스킵 0
    - `:services:commercecore-service:integrationTest`: 309건 통과, 실패 0, 스킵 0
    - `:services:commercecore-service:migrationTest`: 31건 통과, 실패 0, 스킵 0
    - `:services:commercecore-service:postgresTest`: 276건 통과, 실패 0, 스킵 0
  - `.venv-api/bin/python .github/scripts/api/check_structure.py`: 종료 코드 0 (`commercecore-service` 60개 매핑 일치)

## 리뷰 반영 (expand → contract)

PR #461 독립 리뷰 지적을 반영했다.

- **원인**: V120에 짝 CHECK(`ck_order_payment_relay_checkout_pg_pair`)를 바로 걸면 롤링 배포 중 구 Core 파드가 공존하거나 Core만 롤백(DB는 V120 유지)할 때 구 코드의 `closeDeclinedCheckout`(`pg_order_id=NULL`, `pg_provider='TOSS'` 잔존)과 `bindPreparedPayment`/`updatePgOrderId`(`pg_provider=NULL`)가 CHECK 위반으로 실패한다.
- **반영**:
  - V120에서 짝 CHECK를 제거하고 허용값 CHECK(`TOSS`, `MOCK_2` 또는 `NULL`)와 `TOSS` 백필만 유지했다.
  - `PaymentRelayService.viewLocked`에 읽기 방어를 추가했다: `pgOrderId == null`이면 `pgProvider = null`을 반환하고, `pgOrderId != null && pgProvider == null`(구 파드가 #454 라우팅 전 토스 전용 경로에서 쓴 행)이면 `TOSS`로 보정해 `PENDING`·`PROCESSING`·`PAID` 전 상태에서 계약 위반 없이 반환한다.
  - 구 Core가 남길 수 있는 두 행 모양(`pg_order_id NULL + pg_provider 'TOSS'`, `pg_order_id 있음 + pg_provider NULL`)의 PostgreSQL 테스트 2건과 V120 expand 호환 테스트를 추가했다(`e86e4fbe` Red 단언 실패 → `0ff1d510` Green 통과).
  - 최종 검증: `scripts/check.sh --base origin/docs/#400-pg-failover-spec --external` 종료 코드 0, 스킵 0 (`test` 173, `integrationTest` 309, `migrationTest` 31, `postgresTest` 278).

## 남은 과제

- 배포 순서: Payment #452(응답에 `pgProvider` 포함) → CommerceCore #455(모든 파드 전환 완료) → Payment #454(2차 PG 라우팅 활성화) → 후속 contract 마이그레이션으로 `order_payment_relay` 짝 CHECK(`(pg_order_id IS NULL) = (pg_provider IS NULL)`) 추가.
- Payment #452·#453·#454와 합쳐진 뒤 두 JVM을 띄운 S1·장애 전환 E2E 시나리오 확인.
- Frontend 결제창 SDK의 `pgProvider` 분기(별도 이슈).
