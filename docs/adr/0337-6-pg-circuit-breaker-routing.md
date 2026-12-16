# ADR 0337-6: PG별 서킷 브레이커와 2차 PG 라우팅

결정 상태: 채택
구현 상태: [결제 요구사항](../design-docs/services/payment/requirements/payment.md)의 PAY-ROUTE·PAY-CB·PAY-DATA-04, [원장 요구사항](../design-docs/services/payment/requirements/ledger.md)의 LED-06에서 추적(구현 이슈 #452–#455)
관련 자료: [PG 장애 대응 흐름](../design-docs/services/payment/design.html#f8) · [ADR 0337-5](0337-5-pg-timeout-and-unknown.md) · [#400](https://github.com/2026-2-rising-sun/Backend/issues/400)

## 문제

토스가 장애 나면 새 결제가 모두 "보내지 않음"이나 결과 불명이 된다. 라이브 방송 중이면 그동안 매출이 0이다. 장애를 판단하는 장치가 없어서 장애 중에도 토스 호출을 계속 보내고, 새 결제를 다른 PG로 돌릴 근거도 없다. 반대로 PG를 잘못 바꾸면 한 결제가 두 PG에 걸려 이중 청구나 미환불이 생긴다.

## 결정

1. **PG마다 서킷 하나.** Resilience4j(`resilience4j-spring-boot3` 2.4.0) 서킷을 PG마다 따로 둔다(`pgToss`, `pgMock2`). 한 PG의 장애가 다른 PG를 막지 않는다.
2. **프로그래매틱으로 감싼다.** PG 어댑터의 공통 호출 지점 `call()` 한 곳을 `CircuitBreaker.decorateSupplier`로 감싸고, `CallNotPermittedException`만 "보내지 않음"으로 바꾼다. 서킷 인스턴스는 `CircuitBreakerRegistry`에서 꺼낸다. 서킷 없는 생성자와 레지스트리 폴백은 두지 않는다.
3. **실패는 결과 값으로 센다(`recordResult`).** 어댑터는 실패를 예외가 아니라 결과 값으로 돌려주므로, 결과 판정 조건으로 실패를 알린다. "보내지 않음"은 항상 실패, "불명"은 HTTP 상태가 없거나 5xx·408·429일 때만 실패, 나머지는 성공이다(PAY-CB-01). 돈의 분류(PAY-PG-01–03)는 바꾸지 않는다.
4. **PG는 새 결제(생성·checkout)에서만 고른다.** 우선순위(TOSS → MOCK_2)대로 서킷이 CLOSED이고 수동 차단이 꺼진 첫 PG다. 없으면 503 `PG_UNAVAILABLE`. 고른 PG는 `payment.pg_provider`에 저장하고 이후 승인·조회·취소·환불·보상은 저장된 PG로만 보낸다(PAY-ROUTE-01–03). checkout의 PG 변경은 `pg_order_id` 회차 증가와 같은 조건부 UPDATE 한 번이고 재선택 판정 조건을 WHERE에 넣는다. 재선택과 승인 시작이 경합해도 CONFIRM을 보낸 PG와 그 시점 행의 `pg_provider`가 같다(PAY-ROUTE-06).
5. **이미 인증된 결제는 옮기지 않는다.** 토스 결제창에서 인증한 결제는 토스에만 있다(`paymentKey`). 승인이 서킷에 막히면 기존 "보내지 않음" 처리대로 CREATED로 되돌리고 결제창(`pg_order_id`)을 비운 뒤 503이다. Commerce는 다음 전달에서 결제창이 바뀐 것을 보고 거절로 처리해 주문을 결제 대기로 되돌린다. 구매자가 결제창을 다시 열면 그 checkout이 PG를 다시 고르므로 MOCK_2로 갈 수 있다. 토스 쪽 인증은 승인되지 않은 채 만료되고 돈은 나가지 않는다. checkout의 재선택 여부는 CONFIRM `pg_call` 판정표로 정한다(PAY-ROUTE-06, 기준 `PgCallRepository.cancelMayHaveLanded`).
6. **스케줄러와 환불 최초 실행은 막히면 건너뛴다.** 결과 불명 조회기, 고객 환불·시스템 보상의 재처리와 접수 직후 최초 실행(`RefundIntakeService.execute`)은 선점·마감 검사보다 먼저 서킷 허가를 확인하고, 허가가 없으면 그 건을 아무것도 바꾸지 않는다(PAY-CB-07). 시도 횟수와 일정을 잃지 않고 회복 뒤 원래 PG로 나간다. 최초 실행에서 건너뛴 환불은 `next_attempt_at`이 접수 시각이라 다음 재처리 주기가 집는다. 선점 전에 받은 허가는 그 건의 첫 PG 호출에 정확히 한 번 쓰고, 같은 주기의 추가 PG 호출(조회 뒤 취소 등)은 각각 일반 경로로 허가를 받는다. 추가 호출이 막혔을 때 환불·시스템 보상은 기존 "보내지 않음" 재시도로 다음 주기에 잇는다. 승인 응답 불일치 보상 취소(`PaymentOutcomeService.compensate`)는 취소 전에 결제를 CANCELED로 선점하고 실패를 재시도하지 않으므로, 취소 대상 키가 결제에 저장된 키와 같으면 CANCELED 선점 전에 허가를 받고 없으면 결제를 바꾸지 않은 채 반환한다. 승인 응답의 키가 저장 키와 달라 취소 대상이 저장 키가 아니면, 복구 조회가 그 키를 다시 찾지 못하므로 미루지 않고 기존처럼 CANCELED로 선점해 취소를 시도한다(새 저장 컬럼은 두지 않는다). UNKNOWN이면 다음 조회 주기가, APPROVING이면 정체 스위퍼(3분) → UNKNOWN → 조회가 보상 취소를 다시 시도하고, 승인 API는 이때 200 APPROVED가 아니라 202로 답한다. 선점 실패를 포함해 PG를 부르지 않고 끝나는 모든 경로에서 쓰지 않은 허가를 반환한다. 첫 호출에서 허가를 다시 받으면 HALF_OPEN 허용 수(5건)를 한 호출이 두 번 쓰고, 반환하지 않으면 허가가 새어 HALF_OPEN이 시험 호출 없이 최대 대기까지 멈춘다.
7. **수동 전환은 DB 플래그.** 운영자는 내부 API로 PG별 "새 결제 차단" 플래그를 켜고 끈다(PAY-ROUTE-05, Payment DB V7). 모든 파드에 적용되고 재시작해도 남는다. 라우팅만 막고 기존 결제의 호출은 막지 않는다. 서킷 강제 OPEN은 쓰지 않는다.
8. **원장은 계정을 나누지 않고 차원 컬럼을 둔다.** `ledger_entry.pg_provider`를 두고 `PG_CUSTODY` 줄에는 필수다(LED-06, `seller_id`와 같은 방식). `pg_payment_key` UNIQUE는 `(pg_provider, pg_payment_key)`로 바꾼다(PAY-DATA-04, V6).
9. **재시도(Retry)는 쓰지 않는다.** 결과 불명은 조회기가, 막힌 승인은 구매자의 재결제(새 결제창)가 다시 시도한다.
10. **헬스 인디케이터는 켜지 않는다.** 켜면 PG가 OPEN일 때 파드 전체가 DOWN으로 보여 재시작되거나 트래픽에서 빠질 수 있다. 서킷 상태는 지표와 전이 로그로 본다(PAY-CB-06). 지표는 `observability` 프로필을 켠 경우에만 관리 포트(`MANAGEMENT_SERVER_PORT`, 기본 9090)의 `/actuator/prometheus`로 나간다. 기본 설정은 `health`만 노출한다.

### 새 결제 차단 플래그 API (#454)

`X-Service-Token` 내부 API다. 계약 원본은 `contracts/api/payment-service.yaml`이고 #454가 컨트롤러와 함께 넣었다. 아래 모양을 바꾸려면 이 ADR을 함께 고친다. 플래그는 V7 `pg_routing_block`에 있고 라우팅은 캐시 없이 매번 읽는다(결제 생성·결제창마다 PG 수만큼 행이 있는 차단 테이블 조회 1번).

| 메서드·경로 | 동작 | 응답 |
|---|---|---|
| `GET /v1/internal/pg-routing-blocks` | 모든 PG의 차단 상태를 우선순위 순서로 | 200 `[{pgProvider, blocked, updatedAt}]`. 바꾼 적 없는 PG는 `blocked=false`, `updatedAt=null` |
| `PUT /v1/internal/pg-routing-blocks/{pgProvider}` | 차단 켜기(멱등, 본문 없음) | 200 `{pgProvider, blocked: true, updatedAt}` |
| `DELETE /v1/internal/pg-routing-blocks/{pgProvider}` | 차단 끄기(멱등) | 200 `{pgProvider, blocked: false, updatedAt}` |

공통: 토큰이 없거나 다르면 401, 모르는 `pgProvider`는 400 `INVALID_REQUEST`. 응답 봉투는 기존 `ApiResponse`다. 경로는 Payment 보안 설정의 내부 API 허용 목록에 넣는다.

## 정책 값

업계에 정해진 표준 수치는 없다. 라이브러리 기본값에서 출발해 바꾸는 값마다 이유를 남긴다. 모든 값은 `resilience4j.circuitbreaker.configs.pg`(두 인스턴스가 상속)와 `payment.pg.*`에 두고 코드에는 숫자를 쓰지 않는다(PAY-CB-05).

| 설정 | 라이브러리 기본값 | 값 | 이유 |
|---|---|---|---|
| 창 종류 | 호출 수 | 호출 수 | 시간 기준 창은 서킷이 파드별이라 한산한 시간에 최소 호출 수를 못 채워 토스가 완전히 죽어도 열리지 않는다 |
| 창 크기 | 100 | 20 | 아래 "창 크기 20" |
| 최소 호출 수 | 100 | 10 | 1–2건의 우연한 실패로는 열리지 않게 한다 |
| 실패율 기준 | 50% | 50% | 카드 거절을 세지 않으므로 평소 실패율은 거의 0이다. 50%면 분명한 장애다 |
| 느린 호출 기준 | 60초 | 8초 | 응답은 오지만 느려진 상태를 잡는다. 승인 응답을 기다리다 202로 넘어가는 기준(8초)과 같다. 완전히 멈춘 PG는 타임아웃 실패로 잡힌다 |
| 느린 호출 비율 | 100% | 50% | 절반 이상이 8초를 넘으면 장애로 본다 |
| OPEN 대기 | 60초 | 30초 | 처음 OPEN이 되면 30초 뒤 다시 시험한다 |
| OPEN 대기 증가 | 끔 | 켬, 2배, 최대 5분 | 조회만 살고 승인은 실패하는 상태라면 OPEN과 HALF_OPEN이 반복된다(플래핑). 다시 열릴 때마다 대기를 늘린다(30초, 60초, …, 5분) |
| OPEN → HALF_OPEN 자동 전환 | 끔 | 켬 | 호출이 없어도 HALF_OPEN으로 넘어가 시험 조회를 시작한다 |
| HALF_OPEN 허용 수 | 10 | 5 | 아래 "HALF_OPEN 시험 호출" |
| HALF_OPEN 최대 대기 | 0(무한) | 30초, 이후 OPEN | 시험 호출이 끝나지 않으면 HALF_OPEN에 갇힌다 |
| 기록·무시 예외 | 모두 기록 / 없음 | 기본값 | 어댑터가 결과를 값으로 돌려주므로 예외가 밖으로 나오지 않는다 |
| 재시도 | — | 쓰지 않음 | 결정 9 |
| 헬스 인디케이터 | — | 끔 | 결정 10 |
| 시험 조회 간격 (`payment.pg.health-probe.interval`) | — | 3초 | HALF_OPEN일 때만 보낸다 |
| 시험 조회 읽기 타임아웃 (`payment.pg.health-probe.read-timeout`) | — | 3초 | 60초면 PG가 멈췄을 때 HALF_OPEN 최대 대기(30초)가 먼저 끝나 판정하지 못한다. 승인·조회·취소의 60초(PAY-PG-04)는 바꾸지 않는다 |
| PG 우선순위 (`payment.pg.routing.order`) | — | TOSS, MOCK_2 | 평소에는 토스만 쓴다 |

### 실패로 셀 결과

| 결과 | HTTP 상태 | 해당하는 경우 | 집계 |
|---|---|---|---|
| 보내지 않음 | 없음 | 연결 실패·연결 타임아웃·시크릿 키 없음 | 실패 |
| 보내지 않음 | 400·401·403 | 우리 키 설정 오류 | 실패. 키는 PG마다 따로라 2차 PG로 넘어가면 해결된다. 인증 오류 알림을 따로 둔다 |
| 불명 | 없음 | 읽기 타임아웃·응답 중 끊김·분류하지 못한 예외 | 실패 |
| 불명 | 5xx·408·429 | PG 장애·PG 쪽 시간 초과·호출 제한 | 실패 |
| 불명 | 그 밖의 4xx(`ALREADY_*`, 409 멱등 처리 중 등) | PG는 정상이고 같은 요청이 처리 중이거나 코드를 읽지 못함 | 성공 |
| 불명 | 200 | 결제 상태가 기대와 다름 | 성공 |
| 거절 | 4xx | 카드 거절 등 업무 거절, 시험 조회의 404 | 성공 |
| 성공 | 200 | 정상 | 성공 |

판정은 결과 종류와 HTTP 상태만 본다. 3xx 같은 예외적인 응답은 성공으로 세는 한계가 있다.

### 창 크기 20

창 크기는 "2차 PG로 넘어가기 전에 실패 **호출**을 몇 건 감수할지"를 정한다. 정상이던 PG가 갑자기 죽으면 최근 20건은 성공으로 차 있어서, 실패율 50%에 닿으려면 파드 하나에서 실패 호출이 10건 쌓여야 한다. 서킷은 결제가 아니라 PG 호출을 센다. 실패한 결제 1건은 승인 재호출(같은 멱등 키 재시도, PAY-CONFIRM-10)과 결과 불명 조회로 여러 호출을 만들므로, 실제로는 실패한 결제 몇 건만으로 열릴 수 있다. 로컬 3서비스 E2E(2026-12-02, 기본 서킷 값, 토스 503)에서는 결제 2건이 승인 confirm 4건(결제마다 첫 호출과 같은 멱등 키 재시도)과 결과 불명 조회 6건, 합계 실패 호출 10건을 만들어 OPEN이 됐다. 빨리 넘어가는 쪽은 돈 위험이 없다. 막힌 승인은 보내지 않고, 이미 정해진 결제는 원래 PG에서 기다린다. 대신 짧은 흔들림에도 평소 쓰지 않는 2차 PG로 넘어갈 수 있다. 기본값 100이면 실패 호출 50건이라 라이브 중에 받아들이기 어렵고, 10이면 5건에 열려 이 흔들림 위험이 더 커진다. 운영 지표에서 전환이 늦거나 잘못 전환되면 이 기준(감수할 실패 호출 수)으로 다시 정한다.

### HALF_OPEN 시험 호출

HALF_OPEN의 허용 5건은 먼저 들어온 실제 호출이 차지한다. 구매자의 승인이나 스케줄러의 조회가 그대로 시험 호출이 되고, 6번째부터는 막힌다. Resilience4j는 시험 호출을 직접 보내 주지 않으므로, 실제 호출이 없을 때를 위해 HALF_OPEN일 때만 서킷을 거쳐 없는 주문번호로 결제 조회를 보낸다(PAY-CB-04). 404는 성공이다. OPEN에서는 어차피 막히므로 보내지 않는다. 회복까지는 OPEN 30초에 시험 5건(3초 간격 약 15초)을 더해 약 45초다.

## 대안과 감수한 비용

| 대안 | 택하지 않은 이유 |
|---|---|
| `@CircuitBreaker` 애너테이션과 폴백 메서드 | 공통 지점 `call()`은 private이라 프록시가 적용되지 않고 오류 없이 조용히 동작하지 않는다. public 메서드마다 애너테이션·폴백을 반복해야 하고, 폴백은 이름으로 찾아 시그니처 실수가 장애 때 드러난다. 폴백 예외 타입을 넓게 쓰면 PG에 승인을 보낸 뒤 생긴 예외까지 "보내지 않음"이 되어 이중 청구 위험이 생긴다 |
| 실패 결과를 예외로 바꿔 던지고 바깥에서 값으로 되돌리기 | 이미 있는 분류 코드를 둘로 쪼개야 한다 |
| 서킷 하나를 모든 PG가 함께 쓰기 | 한 PG의 장애로 다른 PG까지 막힌다 |
| 운영자가 서킷을 강제 OPEN | 요청을 받은 파드 하나에만 걸리고 재시작하면 사라진다. 이미 그 PG에 있는 결제의 승인·환불까지 막는다 |
| 서킷 상태를 파드 간 공유(Redis 등) | 공유 저장소 장애가 결제 경로에 들어온다. 파드별 서킷도 각자 실패를 보면 열리므로 지금은 감수한다 |
| 승인이 막혀도 Core가 처리 기한까지 같은 승인을 다시 보냄 | 코드상 막힌 승인은 결제창을 비우므로 Core는 다음 전달에서 거절로 처리한다. 이 경로를 그대로 쓰면 재결제 때 PG를 다시 고를 수 있어 별도 재전송 정책이 필요 없다 |
| 원장 계정을 PG별로 나누기(`PG_CUSTODY_TOSS` 등) | PG가 늘 때마다 계정과 분개 규칙이 늘어난다. 차원 컬럼이면 같은 분개 규칙에 PG별 잔액은 집계로 본다 |
| 인증된 결제를 다른 PG로 옮기기 | 인증은 PG 안에만 있어 옮길 수 없다 |

감수한 비용: 2차 PG로 넘어가기 전 파드당 실패 호출 10건(결제 기준으로는 승인 재호출·결과 불명 조회 때문에 몇 건, E2E에서 2건이라 짧은 흔들림에도 2차 PG로 넘어갈 수 있다), 막힌 승인을 한 구매자는 결제창을 다시 열어야 한다, 서킷이 승인·조회·취소를 함께 세므로 빠른 조회가 많으면 느린 승인의 비율이 묽어진다(이 서킷은 "이 PG에 닿을 수 있는가"를 보는 신호이고 승인 품질 지표가 아니다).

## 알려진 한계

- 서킷 상태는 파드마다 메모리에 따로 있다. 파드마다 열리는 시점이 다르고, 지표 알림은 `max by (name)`으로 모은다.
- Frontend가 `pgProvider`로 결제창을 나누기 전까지 MOCK_2로 정해진 결제는 실제 화면에서 결제창을 열 수 없다([Frontend#111](https://github.com/2026-2-rising-sun/Frontend/issues/111)에서 진행).
- 결과 불명 조회 간격·마감(30분)과 거래 대사는 바꾸거나 만들지 않는다. 장애가 마감보다 길면 UNKNOWN 결제는 회복 뒤 마지막 조회 1번을 받고, 그래도 불명이면 사람이 확인한다(PAY-CB-07).
- 승인 응답 불일치 보상 취소는 허가를 받고 보낸 취소가 성공하지 못하면(응답 있는 "보내지 않음", 불명) 지금처럼 CANCELED로 두고 ERROR 로그로 사람이 확인한다. 자동 재시도는 없다.
- 승인 응답 키가 저장 키와 다른 불일치에서 서킷이 취소를 막으면 결제는 CANCELED가 되고 PG에는 그 결제가 남는다. `[사람 확인 필요]` ERROR 로그의 두 키(실제 취소 대상, 저장 키)로 사람이 복구한다.
- 허가가 없어 보상 취소를 미룬 UNKNOWN 결제도 결과 불명 조회 마감(30분)이 지나 조회가 멈추면 재시도가 멈춘다. 기존 마감 ERROR 로그(`payment.recovery.deadline`)로 사람이 확인한다.
- 2순위 PG는 평소 호출이 없어 건강한지 모른다. 2순위가 HALF_OPEN이면 고르지 않는다.
- 다시 고를 수 없는 결제(PG에 닿았을 수 있는 CONFIRM 기록이 있는 CREATED 결제)는 저장된 PG에 남는다.
- 확인한 것(#453): 2.4.0에서 OPEN 대기 지수 증가(`enable-exponential-backoff`·`exponential-backoff-multiplier`·`exponential-max-wait-duration-in-open-state`)와 `record-result-predicate`(`PgFailurePredicate`)는 yml만으로 운영 빈에 붙는다. `CircuitBreakerConfigCustomizer`는 필요 없다. 근거는 운영 설정으로 띄운 `PgCircuitWiringTest`(30초 → 60초 → 최대 5분)와 `PgCircuitConfigBindingTest`(판정 조건 클래스)다.
- 확인하지 않은 것: 토스 조회 API의 404 오류 코드와 429 응답 형태, 토스 승인의 실제 지연 분포.

## 배포 순서와 기존 데이터

- **배포·활성화 순서: Payment(#452, #453–#454 코드 배포 가능) → 모든 CommerceCore 파드 #455 전환 → MOCK_2 후보 활성화(`payment.pg.mock2` 설정 + MOCK_2 새 결제 차단 플래그 해제) → 후속 contract 마이그레이션.**
  - Payment(#452)를 먼저 배포해야 한다. 계약에서 Payment 응답의 `pgProvider`는 필수이고, #455 이후 Core는 `pgProvider`가 없거나 모르는 값인 Payment 응답을 계약 위반으로 거부한다. Core를 먼저 배포하면 아직 `pgProvider`를 주지 않는 Payment의 생성·checkout·조회 응답을 모두 거부해 결제가 멈춘다. 역순 배포를 금지한다. Payment를 먼저 배포하면 지금 Core는 모르는 필드를 무시하므로 영향이 없다.
  - **MOCK_2 미활성 전제:** 모든 Core 파드가 #455가 되기 전, 그리고 Core를 V120 이전으로 롤백하는 동안에는 MOCK_2가 라우팅 후보가 아니어야 한다(`payment.pg.mock2` 미설정 또는 MOCK_2 새 결제 차단 플래그 ON). 구 Core 파드는 `pg_provider`를 쓰지 않거나(생성·재오픈 시 `null`) 이전 값을 그대로 남길 수 있어(신 파드가 저장한 행을 구 파드가 재오픈하면 `pg_order_id`만 바뀌고 옛 `pg_provider`가 남아 `null`뿐 아니라 틀린 비-null 값이 될 수 있음), 신 Core의 `pg_order_id 있음·pg_provider null → TOSS` 읽기 보정의 전제가 깨진다.
- **Core 기존 행 백필과 expand → contract(#455).** V120(expand)은 `order_payment_relay.pg_provider`를 추가하고 결제창이 있는 기존 행(`pg_order_id` 있음)만 `TOSS`로 채우며 허용값 CHECK(`TOSS`, `MOCK_2`)만 건다. 결제창이 없는 행(결제 준비 전, 승인 거절 뒤 결제창이 비워진 행)은 NULL로 두어 `RelayPaymentState`의 "`pgOrderId`가 null이면 `pgProvider`도 null" 규칙과 맞춘다. 구·신 Core 공존과 Core 롤백 호환을 위해 `pg_order_id`·`pg_provider` 짝 CHECK는 모든 Core 파드가 #455 이상이 된 뒤 구 파드가 남긴 두 행 모양을 정리하고 후속 contract 마이그레이션으로 추가한다.
- Payment 쪽 기존 결제(`payment.pg_provider`)는 이미 NOT NULL이고 모두 TOSS라 백필이 없다. 원장 PG_CUSTODY 줄은 V6가 TOSS로 채운다(LED-06).

## 영향

- Payment: PG 포트와 MOCK_2 어댑터(#452), PG별 서킷(#453), 라우팅과 차단 플래그(#454). V6(`ledger_entry.pg_provider`, 복합 UNIQUE), V7(차단 플래그 테이블).
- CommerceCore: 결제 생성·checkout·조회 응답의 `pgProvider`를 `pgOrderId`와 같은 UPDATE로 저장하고 `RelayPaymentState`로 전달한다. checkout 503은 그대로 전달한다(#455).
- Infra: MOCK_2 로컬 Mock과 장애 주입(Infra#72), 알림 규칙(OPEN 지속, 두 PG 모두 불가, 플래핑, PG 인증 오류, PG별 새 결제 비율).
