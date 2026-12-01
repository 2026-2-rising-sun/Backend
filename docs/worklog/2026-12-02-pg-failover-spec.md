# PG 장애 대응 스펙 정리 (#400)

토스 장애 때 새 결제를 2차 PG(MOCK_2)로 돌리는 기능의 요구사항·계약·결정을 코드보다 먼저 고정했다. 하위 구현 이슈(#452–#455)는 여기서 정한 요구사항 ID로 Red 테스트를 쓴다. 코드와 마이그레이션은 바꾸지 않았다.

## 변경

| 대상 | 내용 |
|---|---|
| [결제 요구사항](../design-docs/services/payment/requirements/payment.md) | `PAY-ROUTE-01–06`, `PAY-CB-01–07`, `PAY-DATA-04`를 미완료로 추가. `PAY-PG-01–04`를 MOCK_2에도 적용. 막힌 승인의 흐름과 PG 재선택 판정표를 적었다. 미완료 항목이 생겨 상태를 `진행 중`으로 바꿨다 |
| [원장 요구사항](../design-docs/services/payment/requirements/ledger.md) | `LED-06`(PG_CUSTODY 줄의 `pg_provider` 필수) |
| [ADR 0337-6](../adr/0337-6-pg-circuit-breaker-routing.md) | PG별 서킷, 프로그래매틱 감싸기, `recordResult` 판정, 생성·checkout에서만 라우팅, 인증된 결제는 옮기지 않음, DB 차단 플래그, 원장 차원 컬럼. 정책 값 표와 근거, 대안, 알려진 한계 |
| `contracts/api/payment-service.yaml` | 생성·checkout·조회 응답에 `pgProvider`(enum `TOSS`·`MOCK_2`, 필수). 생성·checkout 503 `PG_UNAVAILABLE`. 승인 503 설명에 서킷 차단 추가 |
| `contracts/api/commercecore-service.yaml` | `RelayPaymentState.pgProvider`(필수, `pgOrderId`처럼 null 가능). 결제창 다시 열기 503 전달. 승인 503 뒤 결제 대기로 돌아가는 설명 |
| Payment [목표 설계](../design-docs/services/payment/design.md#8-pg-장애-대응-2차-pg-권장-mock) | 흐름 8을 위 동작으로 고쳤다. "결제창을 열기 전에만 바꿀 수 있다"·"4xx는 세지 않는다"를 지우고 막힌 승인 → 결제 대기 → 다시 열 때 재선택으로 바꿨다. ERD 표·마이그레이션 순서·내부 API 표·엣지 52·열린 질문 4를 함께 고쳤다. 수작업 HTML도 같은 내용으로 고쳤다 |
| Payment [개요](../design-docs/services/payment/overview.md)·[ERD](../design-docs/services/payment/erd.md) | 계획 절을 추가해 V6(#452)·V7(#454)을 현재 스키마와 구분했다 |
| [주문·결제 흐름](../design-docs/flows/order-payment.md) | 승인 503에 서킷 차단이 포함되고 결제창을 다시 열면 PG를 다시 고른다는 설명 |

판단한 것:

- 새 결제 차단 플래그 API(`/v1/internal/pg-routing-blocks`)는 경로·응답을 ADR과 PAY-ROUTE-05에 고정하고, 계약 YAML에는 넣지 않았다. 경로 검사기(`check_structure.py`)가 코드에 없는 문서 경로를 실패로 보고하고, 계약 기준이 예외 목록을 금지하기 때문이다. YAML은 #454가 컨트롤러와 함께 추가한다. 검사기 실패는 아래 검증에서 실제로 확인했다.
- 대사·정산 DDL의 목표 설계 번호(V6·V7)는 PG 장애 대응이 먼저 쓰므로, 착수할 때 다음 빈 번호로 정한다고 적었다.
- 결제창을 처음 여는 Core 경로(결제 생성 재전달)는 Payment 503을 재전달 대상으로 기록한다. 이 경로의 응답은 바꾸지 않았고, 503 전달은 이미 준비된 결제의 결제창 다시 열기에만 적었다.

## 검증

로컬 macOS, 이 worktree의 `.venv-api`(Python 3, `.github/scripts/api/requirements.txt` 설치)에서 실행했다.

| 명령 | 결과 |
|---|---|
| 차단 플래그 경로를 YAML에 넣은 상태의 `check_structure.py` | `코드에 없는 문서 API` 3건(GET·PUT·DELETE)으로 실패. 경로를 빼고 다시 실행해 일치 |
| `scripts/render-api-docs.sh --check` | 종료 코드 0, 불일치 0 |
| `.venv-api/bin/python scripts/render_design_docs.py --check` | 종료 코드 0, 불일치 0(수작업 `design.html`은 MD 해시 표식 갱신) |
| `scripts/check-docs.sh` | 종료 코드 0, 오류 0 |
| `scripts/check.sh --base origin/dev` | 종료 코드 0. 선택된 검사는 문서·API 문서·설계 문서·API 경로이고 Gradle 테스트는 선택되지 않았다 |

문서 검사는 링크·구조·생성 최신성만 본다. 계약과 실제 응답의 일치, 서킷 동작은 구현 PR의 테스트가 확인한다. API 문서 생성기는 입력 해시가 모든 계약을 포함해 바뀌지 않은 서비스의 `api.md`·`api.html`도 해시 줄이 갱신됐다.

## 리뷰 반영

PR #458 독립 리뷰 5건을 반영했다.

- PAY-ROUTE-06: PG 변경은 판정 조건을 WHERE에 넣은 회차 증가 UPDATE 한 번이고, 재선택과 승인 시작이 경합해도 CONFIRM을 보낸 PG와 그 시점 행의 `pg_provider`가 같다.
- PAY-CB-07: `origin/dev` 코드에서 `RefundRequestListener`가 접수 커밋 뒤 `RefundIntakeService.execute`로 실행기를 바로 부르고, 실행기가 같은 `claim`으로 선점하는 것을 확인했다. 이 최초 실행에도 선점 전 허가 확인을 적용하고, 접수 행의 `next_attempt_at`이 접수 시각이라 건너뛴 건은 다음 재처리 주기가 집는다고 적었다. 허가는 건마다 한 번만 얻어 선점과 PG 호출까지 쓰고 선점 실패 때 반환한다(HALF_OPEN 허용 수 이중 소비 방지).
- 배포 순서(Payment #452 → CommerceCore #455, 역순 금지)와 Core 기존 행 백필을 ADR과 흐름 8에 적었다. 백필은 결제창(`pg_order_id`)이 있는 행만 TOSS로 했다. 결제 바인딩만 있고 결제창이 비워진 행까지 TOSS로 채우면 `RelayPaymentState`의 "`pgOrderId`가 null이면 `pgProvider`도 null" 규칙과 어긋나기 때문이다.
- 승인 503 설명: 다시 열면 PAY-ROUTE-06 판정에 따라 PG를 다시 고르거나 기존 PG를 유지한다(응답이 있었던 보내지 않음은 유지). Payment·CommerceCore 계약과 주문·결제 흐름을 함께 고치고 API 문서를 다시 만들었다.

### 재리뷰 반영

PAY-CB-07의 "허가를 한 번 얻어 PG 호출까지 재사용"은 한 주기에 PG를 두 번 이상 부르는 경로와 PG를 부르지 않고 끝나는 경로를 다루지 못했다. `origin/dev`에서 다중 호출 경로를 확인했다: 고객 환불 결과 불명 복구(`TossUserRefundExecutor.recover`, 조회 뒤 취소), 시스템 보상(`SystemCompensationExecutor`의 조회 뒤 취소·취소 뒤 조회, `refundApproved`), 결과 불명 조회 뒤 승인 응답 불일치 취소(`UnknownPaymentPoller` → `compensate`). 무호출 종료는 0원 환불, 검증 실패, 마감 멈춤, 선점·보류 0행 등이다. 선점 전 허가는 첫 PG 호출에만 한 번 쓰고, 추가 호출은 일반 경로로 허가를 받으며, PG를 부르지 않고 끝나는 모든 경로에서 허가를 반환하도록 요구사항과 ADR을 고쳤다.

### 3차 리뷰 반영

`PaymentOutcomeService.compensate`(승인 응답 불일치 보상 취소)는 취소 전에 결제를 CANCELED로 선점하고 실패를 재시도하지 않는다(`origin/dev` 확인). 그래서 "추가 호출이 막히면 다음 주기에 이어 처리"가 이 경로에는 성립하지 않았다. PAY-CB-07을 경로별로 나눠, 이 경로는 CANCELED 선점 전에 허가를 받고 없으면 결제를 바꾸지 않고 반환하도록 정했다. UNKNOWN은 다음 조회 주기, APPROVING은 정체 스위퍼 → UNKNOWN → 조회로 재시도된다. `ApprovalService.done`은 지금 `compensate`가 false면 200 APPROVED로 답하므로, 허가가 없을 때는 202로 답해야 한다고 함께 적었다. 허가를 받고 보낸 취소가 실패한 경우와 조회 마감 뒤 재시도가 멈추는 것은 ADR 한계에 적었다.

### 4차 리뷰 반영

승인 응답의 paymentKey가 저장한 키와 다른 불일치에서 보상 취소를 미루면, 복구 조회는 저장 키로만 조회해 실제 취소 대상 키를 잃는다. 새 저장 컬럼 없이 해결하도록 PAY-CB-07을 고쳤다. 취소 대상 키가 저장 키와 같을 때만 허가가 없으면 미루고, 다르면 기존처럼 CANCELED로 선점해 취소를 시도한다. 성공하지 못하면 `[사람 확인 필요]` ERROR 로그에 두 키를 남긴다. 승인 API는 기존 규칙 그대로 409 `PAYMENT_CLOSED`다(`ApprovalService.done` → `ApprovalResult.Closed` → `ApprovalController`). 지금 로그에는 실제 취소 대상 키만 있어서 저장 키를 더하는 일은 #453 몫이다.

## 남은 일

- #452 PG 포트와 MOCK_2, #453 PG별 서킷, #455 CommerceCore `pgProvider` 전달을 병렬로, 이어서 #454 라우팅과 차단 플래그(계약 YAML 포함).
- 시나리오 PR(`PgFailoverScenarioPostgresTest`)로 #400을 닫는다.
- Frontend 결제창 PG 분기는 별도 이슈다. 그전까지 MOCK_2 결제창은 실제 화면에서 열리지 않는다.
