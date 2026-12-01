# Payment

책임: 결제·환불 실행, PG(토스) 연동, 원장, 결과 Outbox.

결제 재설계(#337)가 진행 중이다. 결제 1차(결제 생성·승인·결과 불명 복구·만료)와 환불 요청 접수(#385)는 구현했고, 환불 실행부터는 **새 설계**에만 있다. **현재 코드** 절은 지금 코드에 있는 것만 적는다.

## 새 설계 (결제 재설계)

| 보고 싶은 것 | 문서 |
|---|---|
| 큰 그림·진행 상황 | [실행 계획](../../../worklog/plans/active/337-payment-redesign/README.md) · [#337](https://github.com/2026-2-rising-sun/Backend/issues/337) |
| 수용 기준(ID 원본) | [결제](requirements/payment.md) · [원장](requirements/ledger.md) · [환불](requirements/refund.md) |
| 결정 | ADR [0337-1](../../../adr/0337-1-commerce-relay-internal-api.md) · [0337-2](../../../adr/0337-2-payment-replacement.md) · [0337-3](../../../adr/0337-3-payment-result-delivery.md) · [0337-4](../../../adr/0337-4-ledger-double-entry.md) · [0337-5](../../../adr/0337-5-pg-timeout-and-unknown.md) · [0337-6](../../../adr/0337-6-pg-circuit-breaker-routing.md) |
| 그림으로 보기 | [목표 설계](design.html) |
| 결제 1차 상세 | [결제 1차 계획](../../../worklog/plans/active/337-payment-redesign/phase1-payment.md) · [작은 판단](../../../worklog/plans/active/337-payment-redesign/decision.md) |
| 에이전트 주의점 | [Payment 작업 주의점](../../../../services/payment-service/AGENTS.md) |

## 현재 코드 (결제 1차)

결제 재설계의 V4 스키마와 Commerce용 내부 API 3개(결제 생성·결제창 다시 열기·조회)가 있다. 토스 결제 클라이언트(승인·조회·취소, 결과 4분류)와 승인 처리 서비스(`ApprovalService`·`PaymentOutcomeService`)가 있다. 승인 처리는 검증·APPROVING 전환을 커밋한 뒤 트랜잭션 밖에서 토스를 부르고, 결과를 상태·pg_call·승인 분개·`PaymentApproved` outbox에 한 트랜잭션으로 반영한다. 승인 API(`ApprovalController`)는 검증·APPROVING 전환 뒤 토스 호출·반영을 가상 스레드에 넘기고 최대 8초(`payment.approval.response-wait`)만 기다려, 넘으면 202 PENDING으로 답한다. 결과 불명 복구·만료 스케줄러 3개(`ApprovingSweeper`: APPROVING 3분 정체 → UNKNOWN, `UnknownPaymentPoller`: UNKNOWN을 토스에 조회해 확정·마감 30분 뒤 ERROR 로그, `PaymentExpiryJob`: 만료된 CREATED → CANCELED)가 `payment.recovery.enabled`(기본 켜짐)일 때 돈다. 분산 락은 없고 조건부 UPDATE로 한 번만 반영한다(#349). 기존 Mock 결제·환불 코드는 [#347](https://github.com/2026-2-rising-sun/Backend/issues/347)에서 지웠다.

- API: [API HTML](api.html) · [계약 YAML](../../../../contracts/api/payment-service.yaml). `X-Service-Token`(commercecore)만 허용하고, 허용 목록(`/v1/internal/payments`, `…/{orderRef}`, `…/{orderRef}/checkouts`, `…/{orderRef}/approval`) 밖의 `/v1/internal/**`는 403이다.
- 결제 키는 `orderRef`다. 같은 orderRef 생성은 `INSERT … ON CONFLICT DO NOTHING`의 영향 행 수로 판단하고, 결제창은 `CREATED`·만료 전 조건부 UPDATE로 회차를 올린다. 상세는 [#348 설계서](../../../worklog/plans/active/337-payment-redesign/phase1/348-create-api.md#api).
- DB: [ERD 설명](erd.md) · [관계도](erd.html)
- 결과 이벤트: [계약 YAML](../../../../contracts/events/payment-execution-results.yaml). `PaymentApproved`(키 orderRef, 토픽 `payment.execution.results.v1`)로 교체했다(호환 깨짐). CommerceCore는 주문서 결제 중계(`/v1/order-sheets`, `HttpPaymentRelayClient`)로 새 내부 API를 부르고 `PaymentApproved`를 소비한다. 옛 `HttpPaymentClient` 경로는 #347에서 지운 API를 부르므로 동작하지 않는다.

- 서비스 간 흐름: [주문·결제](../../flows/order-payment.md) · [환불](../../flows/refund.md)

## 원본·갱신

[구현](../../../../services/payment-service/src/main/java) · [마이그레이션](../../../../services/payment-service/src/main/resources/db) · [서비스 경계](../../../../ARCHITECTURE.md)

API 계약 변경 후 HTML을 재생성한다. DB·상태 변경은 MD의 근거·조건·실패 경로를 확인하고 HTML도 재생성한다. MD에 없는 전이를 시각 자료에만 추가하지 않는다.

## Payment 결제 실행

<!-- visual: relations -->

결제 재설계(#337)의 `payment.status`다. 이 문서는 지금 코드에 있는 전이만 적는다. 환불은 [목표 설계](design.html#states)에 있다.

기준: 결제 1차 코드(결제 생성·결제창 #348, 승인 처리·승인 API #338, 결과 불명 복구·만료 #349).

[시각 자료](overview.html)

### 범위와 불변조건

상태는 setter로 바꾸지 않고 이전 상태 조건부 UPDATE로만 바꾼다. 0행이면 다시 읽어 판단한다. 토스 호출은 DB 트랜잭션 밖이고, 호출 전에 APPROVING과 호출 기록(pg_call, 결과 UNKNOWN)을 먼저 커밋한다. 토스 결과를 한 번이라도 모르면 CREATED로 되돌리지 않는다. 승인 분개와 `PaymentApproved` outbox는 APPROVED로 바꾸는 UPDATE가 1행일 때만 같은 트랜잭션에서 쓴다. 토스에서 승인됐는데 우리 결제를 APPROVED로 바꿀 수 없으면 CANCELED로 선점한 뒤 토스 응답의 paymentKey로 전액 취소한다. 이미 승인된 결제는 취소하지 않는다. 복구·만료 스케줄러는 분산 락 없이 돌고, 같은 행을 여러 인스턴스가 집어도 조건부 UPDATE라 한 번만 반영된다.

### 전이

| 출발 | 도착 | 조건·부수 효과 |
|---|---|---|
| 신규 | CREATED | 결제 생성. 같은 orderRef는 `ON CONFLICT DO NOTHING` 영향 행 수로 판단한다. 첫 결제창 `{orderRef}-1`. |
| CREATED | CREATED | 결제창 다시 열기. 만료 전일 때만 `pg_order_id`를 다음 회차로 바꾼다. |
| CREATED | APPROVING | 승인 검증 통과. `WHERE status='CREATED' AND pg_order_id·amount·buyer_id 일치 AND expires_at > now()`. 동시 요청은 한 건만 1행이다. 같은 트랜잭션에서 paymentKey 저장, pg_call(CONFIRM, UNKNOWN) 기록. |
| APPROVING | APPROVED | 토스 성공이고 응답(DONE·orderId·totalAmount·paymentKey)이 DB 값과 맞다. 승인 분개(PG 보관금/구매자 예수금)와 `PaymentApproved` outbox를 함께 쓴다. |
| UNKNOWN | APPROVED | 같은 승인 반영 함수(`applyDone`). 불명 뒤 재호출이 성공했거나 조회기가 DONE을 확인했다. 주문이 이미 닫혔어도 같다. 동시에 반영해도 1행만 바뀌고 나머지는 다시 읽어 APPROVED면 끝낸다. |
| APPROVING | CREATED | 첫 호출이 거절이거나 토스에 가지 않았다. `approving_at`과 `pg_order_id`를 비운다. 같은 결제창으로 다시 승인하면 STALE_CHECKOUT이라 새 결제창이 필요하다. |
| APPROVING | UNKNOWN | 첫 호출이 불명이고, 같은 멱등 키로 1번 더 부른 결과도 성공이 아니다. 첫 조회 10초 뒤, 조회 마감은 `payment.recovery.check-deadline`(30분) 뒤. |
| APPROVING | UNKNOWN | 정체 스위퍼. `approving_at`이 3분(`approving-stuck-after`) 넘게 지났다(승인 처리 중 서버 종료 등). 바로 조회(`next_check_at = now()`), 마감 30분 뒤. 바깥 `AND status='APPROVING'`으로 동시 실행에도 한 번만 바뀐다. |
| UNKNOWN | UNKNOWN | 조회기. 조회 차례가 되면 토스를 부르기 전에 다음 조회를 예약해 선점한다(`WHERE status='UNKNOWN' AND next_check_at <= now()`, 0행이면 다른 인스턴스가 집음). 간격은 불명이 된 뒤 지난 시간이 40초 미만 30초, 100초 미만 1분, 이후 5분이고 마감을 넘기지 않는다. 조회 결과가 IN_PROGRESS 등·거절·보내지 않음·불명이면 유지하고 마지막 토스 상태를 `pg_status`에 남긴다. PARTIAL_CANCELED는 사람 확인 ERROR 로그. |
| UNKNOWN | UNKNOWN | 조회 마감이 지났다. `next_check_at = NULL`로 조회 대상에서 빼고(1행일 때만) `payment.recovery.deadline` ERROR 로그를 1번 남긴다. 토스를 부르지 않는다. 이후는 거래 대사가 맡는다. |
| APPROVING | CANCELED | 토스 성공인데 응답이 맞지 않아 보상 취소한다. 토스 취소 전에 CANCELED로 선점하고(조건부 UPDATE 한 번), 취소가 성공이 아니면 CANCELED로 두고 사람 확인용 ERROR 로그를 남긴다(자동 재시도 없음). |
| UNKNOWN | CANCELED | 같은 보상 취소. 조건은 `status IN ('APPROVING','UNKNOWN','CREATED')`. 0행이고 결제가 APPROVED(이후)면 토스 취소를 부르지 않는다. |
| CREATED | CANCELED | 같은 보상 취소(토스는 승인했는데 우리 결제가 이미 CREATED로 돌아간 경우). |
| UNKNOWN | CREATED | 조회 결과 ABORTED·EXPIRED. `approving_at`·`pg_order_id`·`next_check_at`·`check_deadline_at`을 비운다. 새 결제창으로 다시 결제한다. `WHERE status='UNKNOWN'`. |
| UNKNOWN | CANCELED | 조회 결과 CANCELED(전액 취소). 분개 없이 닫고 WARN 로그. `WHERE status='UNKNOWN'`. |
| CREATED | CANCELED | 만료. `expires_at < now()`인 CREATED를 묶음으로 닫는다. 분개·이벤트 없음. 승인 시작(`expires_at > now()`)과 같은 행을 노려도 한쪽만 1행이다. |

### 구현과 검증 근거

- `ApprovalService.java`: 검증·APPROVING 전환(`start`), 토스 호출·재호출(`process`)
- `PaymentOutcomeService.java`: `applyDone`·`applyDeclined`·`applyNotSent`·`applyUnknown`·`compensate`·`applyQuery`(조회 결과)
- `ApprovingSweeper.java`·`UnknownPaymentPoller.java`·`PaymentExpiryJob.java`: 복구·만료 작업. `RecoveryScheduler.java`가 `payment.recovery.enabled`일 때 주기 실행
- `PaymentRepository.java`: 조건부 UPDATE(`startApproval`·`approve`·`revertToCreated`·`markUnknown`·`markCanceled`·`sweepStuckApproving`·`stopChecking`·`claimCheck`·`revertUnknownToCreated`·`cancelUnknown`·`expireCreated`)
- `PaymentService.java`: 생성·결제창

관련 테스트: `ApprovalValidationTest.java`(H2) · `ApprovalOutcomePostgresTest.java` · `ApprovalConcurrencyPostgresTest.java` · `ApprovingSweeperPostgresTest.java` · `UnknownPaymentPollerPostgresTest.java` · `PaymentExpiryPostgresTest.java` · `RecoveryConcurrencyPostgresTest.java` · `PaymentScenarioPostgresTest.java` · `PaymentCreateServiceTest.java` · `PaymentCheckoutServiceTest.java`.

테스트 링크는 검증 경로다. 실제 실행 결과는 워크로그와 PR 본문에 있다.

## Payment 환불 실행

환불 요청 접수(#385)와 고객 환불 실행(#370)이 있다. `RefundRequestListener`가 `commerce.refund.requests.v1`을 받아 `RefundRequestParser`로 봉투·키·요청 ID·목적·금액을 확인하고, 해석할 수 없으면 `commerce.refund.requests.v1.payment.dlt`로 보낸다(`RefundConsumerConfiguration`: DB 장애만 무한 재시도, 그 밖은 5회 재시도 뒤 DLT). `RefundIntakeService`는 refund_request_id로 한 번만 접수하고 원문을 저장한다.

- 결제가 없거나 paymentId가 없거나 다르면, 또는 같은 결제에 진행 중인 시스템 보상이 있으면 돈을 움직이지 않고 FAILED 결과를 같은 트랜잭션의 outbox로 `payment.refund.results.v1`에 보낸다.
- 같은 요청·같은 본문은 저장한 결과를 그대로 다시 보낸다. 다른 본문은 `refund_request_conflict`에 기록하고 결과를 보내지 않는다.
- 유효한 요청은 PROCESSING으로 접수하고 `RefundIntakeService.execute`의 목적별 분기에서 끝난다. 시스템 보상은 `SystemCompensationExecutor`가 실행한다.
- 고객 환불 실행(`TossUserRefundExecutor`): `claim`으로 선점하고, 결제 행 잠금 안에서 상태·판매자 주문·누적 한도를 검사한 뒤 UNKNOWN으로 예약해 커밋하고 트랜잭션 밖에서 토스 취소를 부른다. PROCESSING은 토스에 가지 않은 상태, UNKNOWN은 갔을 수 있는 상태다. UNKNOWN은 결제 조회의 `cancels[]`에서 요청별 취소 사유로 자기 취소를 찾고, 없으면 같은 멱등 키(`refund_request_id`)로 다시 요청한다. 토스 장애로는 FAILED로 끝내지 않는다. HTTP 응답을 받은 NotSent는 UNKNOWN을 유지하고, 응답 없는 연결 실패만 자기 선점일 때 PROCESSING으로 되돌린다. 예약은 결제 잠금 뒤 선점(`attempt_count`)을 다시 확인하고 건다. 재시도는 첫 시도부터 30분까지 기존 주기, 24시간까지 10분 간격이다. 24시간이 지나면 UNKNOWN에 `next_attempt_at` NULL로 멈추고 `payment.refund.deadline` ERROR 로그를 한 번 남긴다. 전체 0원 요청은 결제가 APPROVED·PARTIALLY_REFUNDED·REFUNDED이면 토스·분개·결제 변경 없이 SUCCEEDED(0)로 답한다.
- 성공 반영(`RefundSettlement.settle`): 한 트랜잭션에 환불 SUCCEEDED·결과 outbox, 결제 환불액·상태, `refund_item`, LED-REFUND-01 분개를 쓴다. 환불 행 조건부 UPDATE가 먼저라 동시 호출도 한 번만 반영하고, 결제 UPDATE가 0행이면 전체를 롤백한다.
- 실행 공용 기반: `execute`는 목적별로 `UserRefundExecutor`(`refund/service/user`, #370)와 `CompensationExecutor`(`refund/service/compensation`, #386)를 부른다. 보상 쪽 구현은 `SystemCompensationExecutor`다. 확정 결과는 `RefundResultService.record`(조건부 UPDATE + 같은 트랜잭션 outbox, 시스템 보상만 FAILED 뒤 재확정)로, 재처리는 `RefundRepository.findDue`(목적별, next_attempt_at이 지난 PROCESSING·UNKNOWN)와 `claim`(선점)으로 한다. 토스 부분 취소는 `TossPaymentsClient.cancel(…, cancelAmount)`다.
- `execute`는 이번에 새로 넣은 행에서만 불린다. 같은 요청을 다시 받아도, 커밋 뒤 `execute` 전에 죽었거나 `execute`가 예외를 던져도 다시 불리지 않는다. 끝나지 못한 PROCESSING은 실행 PR의 재처리 스케줄러(REF-EXEC-01)가 집어야 한다.

시스템 보상은 `SystemCompensationExecutor`가 결제를 막고 토스 조회로 SUCCEEDED·NO_CHARGE를 확정한다. 토스 장애로는 FAILED를 보내지 않고 UNKNOWN으로 조회·같은 키 재요청을 하며, 첫 예약부터 24시간이 지나면 멈춰 사람이 확인한다. 상태 변경과 취소는 선점한 `attempt_count`를 조건으로 한다. 끝나지 못한 건은 `CompensationRetryJob`이 `payment.recovery.enabled`일 때 다시 집고, 간격과 대기 여유는 `payment.refunds.compensation.*`로 정한다. 소비자는 `payment.refunds.consumer-enabled`(기본 켜짐)로 끈다. 목표는 [환불 요구사항](requirements/refund.md)과 [목표 설계](design.html#states)에 있다. 지운 Mock 구현은 `e5a1b66bf3b06a971b1242dd02bd623e717c2902`에서 볼 수 있다.

## PG 장애 대응 (계획, #400)

아직 코드가 없다. 지금 `pg_provider`는 항상 TOSS이고 서킷 브레이커가 없다. 목표 동작의 원본은 [결제 요구사항](requirements/payment.md#pg-라우팅)의 PAY-ROUTE·PAY-CB와 [ADR 0337-6](../../../adr/0337-6-pg-circuit-breaker-routing.md)이고, 흐름은 [목표 설계 흐름 8](design.html#f8)에 있다.

- 결제 생성과 checkout에서 우선순위(TOSS → MOCK_2)대로 서킷이 CLOSED이고 수동 차단이 꺼진 PG를 고른다. 없으면 503 `PG_UNAVAILABLE`이고 결제 행을 바꾸지 않는다. 이후 호출은 저장된 PG로만 간다.
- 전이는 위 표와 같다. 서킷에 막힌 승인은 "토스에 가지 않음"과 같은 APPROVING → CREATED(`pg_order_id` 비움, 503)이고, 결제창 다시 열기(CREATED → CREATED)가 PAY-ROUTE-06 판정표로 PG를 바꿀 수 있다는 점만 달라진다.
- 서킷이 열린 동안 결과 불명 조회기·고객 환불·시스템 보상은 그 건을 건너뛰고 시도 횟수와 일정을 바꾸지 않는다.
- DB 변경(V6, V7)은 [ERD 계획](erd.md#계획-pg-장애-대응-452-454)에 있다.
