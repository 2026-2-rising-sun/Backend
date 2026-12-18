# 기록 위치 기준

무엇을 어디에 쓸지 정할 때 적용한다. 한 사실은 한 곳에만 쓰고, 다른 곳에서는 이름이나 링크로 가리킨다. 같은 값을 여러 곳에 쓰면 한쪽만 바뀌어 어긋나기 쉽다.

## 위치별 역할

| 분류 | 무엇을 | 어디에 |
|---|---|---|
| 현재 동작 | 코드로 드러나는 동작 | 코드 |
| 현재 동작 | 코드로 드러나지 않는 이유·제약 | 주석(`//`, Javadoc, SQL, yml) |
| 현재 동작 | 서비스 사이의 약속 | `contracts/` YAML |
| 변경 | 할 일 | GitHub 이슈 |
| 변경 | 구현 전 합의와 그 기록 | `docs/specs/<이슈번호>-<slug>/`(Spec Kit, 구현 뒤에도 남김) |
| 변경 | 수용 기준 | 테스트 `@DisplayName`의 ID |
| 변경 | 알고도 미룬 한계 | `docs/tech-debt.md` |
| 근거 | 결정 | `docs/adr/` |
| 근거 | 한 번 확인한 검증 | PR 본문 |
| 근거 | 나중에 다시 비교할 측정 | `docs/reports/` |
| 운영 | 사람이 실행하는 절차 | `docs/runbooks/` |
| 공통 이해 | 제품 소개 | `README.md` |
| 공통 이해 | 서비스 경계·원본 소유 | `ARCHITECTURE.md` |
| 공통 이해 | 흐름 그림 | `docs/assets/diagrams/`의 SVG와 탐색용 HTML |
| 공통 이해 | 업무 용어 | `docs/glossary.md` |
| 작업 방법 | 규칙 | `AGENTS.md`, `docs/guides/` |
| 작업 방법 | 양식 | `docs/templates/` |
| 팀 공유 | 코드와 함께 바뀌지 않고 사람이 자주 보는 자료 | Notion |

현재 동작을 MD로 다시 설명하지 않는다. 코드·계약과 어긋나도 검사로 잡을 수 없기 때문이다. 예외는 두 가지이고, 각각 어긋나지 않게 할 방법을 함께 둔다.

- 흐름 그림: 흐름을 바꾸는 PR에서 SVG와 HTML을 함께 고친다.
- runbook: 절차에 필요한 지표·설정·SQL만 쓰고, SQL은 테스트로 검증한다(예: `StuckRefundRunbookPostgresTest`).

## 코드 안의 위치

| 위치 | 읽는 사람 | 쓰는 것 | 쓰지 않는 것 |
|---|---|---|---|
| 코드: 이름·타입·enum·상수·검증 어노테이션·DB 제약 | 모두 | 값, 상태, 허용 범위, 전이 | 코드로 표현할 수 있는데 대신 쓴 설명 |
| `@DisplayName` | 기능을 바꾸려는 사람 | 깨지면 안 되는 업무 규칙과 ID | 구현 방법 |
| `//` | 바로 아래 코드를 고치려는 사람 | 그 자리에서 이렇게 고른 이유, 코드만 봐서는 모르는 제약 | 동작을 옮겨 쓴 문장 |
| 클래스 `/** */` | 이 클래스를 고치거나 쓰려는 사람 | 책임, 트랜잭션·호출 경계와 그 이유, 관련 수용 기준 ID | 메서드 목록 |
| 메서드 `/** */` | 같은 서비스 안에서 호출하는 사람 | 이름으로 드러나지 않는 호출 조건, 반환 의미, 부작용 | 모든 메서드에 붙이는 형식적인 설명 |
| 마이그레이션 SQL 주석 | 스키마를 바꾸려는 사람 | 테이블·열·인덱스·제약을 이렇게 만든 이유 | 열 목록 설명 |
| 설정 yml 주석 | 값을 바꾸려는 사람 | 값이나 스위치를 둔 이유, 바꾸면 생기는 일 | 키 이름을 풀어 쓴 문장 |
| `contracts/` `description` | 다른 서비스·Frontend 개발자 | 호출·소비에 필요한 약속: 필드 뜻, 단위·시간대, 오류 코드와 조건, 재시도 안전성, 중복·순서 | 우리 쪽 구현, 클래스 이름, 정한 이유 |

## 헷갈리는 경계

| 선택 | 기준 |
|---|---|
| 코드 vs 주석 | 이름이나 상수로 표현할 수 있으면 코드로 쓴다. |
| `//` vs `/** */` | 몇 줄 안의 선택이면 `//`, 클래스 전체의 경계나 호출하는 쪽이 알아야 하는 조건이면 `/** */`. |
| 주석 vs ADR | 이유가 한 파일 안에서 끝나면 주석. 여러 모듈·서비스에 걸치거나 버린 대안이 있으면 ADR에 쓰고, 주석에는 ADR 번호만 쓴다. |
| 계약 vs ADR | 소비자가 지켜야 하는 것은 계약, 그렇게 정한 이유는 ADR. |
| 두 곳에 쓰는 경우 | 서비스 밖에 약속한 값과 조건만 코드와 계약 두 곳에 쓴다. 나머지 문서는 값이 아니라 이름(예: 결제 기한)으로 가리킨다. |
| 테스트 vs 주석 | 깨지면 안 되는 규칙은 테스트, 고칠 사람을 위한 설명은 주석. 주석은 기준을 다시 쓰지 않고 ID로 가리킬 수 있다. |
| tech-debt vs 이슈 | 지금은 하지 않기로 한 한계는 tech-debt, 하기로 한 일은 이슈. |
| reports vs PR | 같은 조건으로 다시 재서 비교할 결과면 reports, 이번 변경을 한 번 확인한 결과면 PR. |

## 정하는 순서

1. 코드로 표현할 수 있으면 코드로 쓴다.
2. 깨지면 안 되는 약속이면 테스트 이름에 ID와 함께 쓴다.
3. 다른 서비스나 Frontend가 알아야 하면 계약 `description`에 쓴다.
4. 이유가 여러 곳에 걸치거나 버린 대안이 있으면 ADR에 쓴다.
5. 이유가 한 곳에만 해당하면 그 위치의 주석에 쓴다.
6. 사람이 직접 실행하는 절차면 runbook에 쓴다.
7. 알면서 미룬 한계면 tech-debt에, 할 일이면 이슈에 쓴다.
8. 어디에도 해당하지 않으면 쓰지 않는다.

## specs 쓰는 법

여러 PR에 걸치거나 구현 전에 합의가 필요한 기능은 [Spec Kit](https://github.com/github/spec-kit)으로 진행한다. 작은 변경(한 PR로 끝나고 합의할 선택이 없는 변경)은 이슈 본문으로 충분하다. 지켜야 할 원칙은 [헌법](../../.specify/memory/constitution.md)에 있고 `/speckit-plan`이 이를 확인한다.

| 단계 | 명령 | 만드는 것 |
|---|---|---|
| 1. 명세 | `/speckit-specify` | `docs/specs/<이슈번호>-<slug>/spec.md`. 왜·범위·시나리오·수용 기준 ID·실패와 복구 |
| 2. 모호한 곳 묻기(선택) | `/speckit-clarify` | spec의 `NEEDS CLARIFICATION`을 질문으로 정리 |
| 3. 구현 계획 | `/speckit-plan` | `plan.md`, 필요하면 `research.md`·`data-model.md`·`contracts/` 초안 |
| 4. 작업 목록 | `/speckit-tasks` | `tasks.md` |
| 5. 일관성 확인(선택) | `/speckit-analyze` | spec·plan·tasks 사이 빠진 것과 모순 |
| 6. 구현 | `/speckit-implement` | 코드·테스트·계약 변경 |

- `/speckit-specify`를 부를 때 `SPECIFY_FEATURE_DIRECTORY=docs/specs/<이슈번호>-<slug>`를 함께 적는다. 적지 않으면 순번(`001-…`) 폴더가 생긴다.
- 수용 기준마다 `<영역>-<기능>-NN` ID를 붙인다. 구현하면서 같은 ID를 테스트 `@DisplayName`에 옮긴다. spec 템플릿은 `.specify/templates/overrides/spec-template.md`다.
- plan의 `contracts/`는 초안이다. 구현 PR에서 저장소의 `contracts/` 원본을 고친다.
- 새 spec을 쓰기 전에 `docs/specs/`에서 같은 서비스·기능을 다룬 spec을 찾아 읽는다. 이어지는 작업이면 새 spec의 `**이전 spec**`에 링크하고, 수용 기준 ID는 이전 번호에 이어 매긴다.
- 마지막 구현 PR에서 spec 폴더를 지우지 않는다. `**상태**`를 `구현 완료(날짜)`와 구현 PR로 바꾸고, 남길 결정은 ADR로, 알면서 미룬 한계는 tech-debt로, 남은 일은 이슈로 옮긴다.
- 끝난 spec의 본문은 고치지 않는다. 구현 당시의 합의로 남기고, 현재 동작은 코드·계약에서 확인한다. 뒤의 spec이 같은 내용을 바꾸면 이전 spec의 상태 줄에 새 spec 링크만 덧붙인다.

## 예시

아래 예시는 모두 저장소에 실제로 있는 문장이다.

### 코드로 쓴다

```java
// OrderService.java
private static final int MAX_ORDER_ITEMS = 100;
```

"최대 100개"를 주석이나 문서로 쓰지 않는다.

### `//`: 이 자리의 선택 이유

```java
// RefundService.java
// SKU를 잠그기 전에 SKU 엔티티를 읽지 않는다. 먼저 읽으면 잠근 뒤에도 이전 재고로 계산해 다른 주문의 예약을 덮어쓴다.
SortedMap<Long, Integer> restockQuantitiesBySkuId = new TreeMap<>();
```

### 클래스 `/** */`: 경계와 그 이유

```java
// ApprovalService.java
/**
 * 토스 결제 승인. ① 검증·APPROVING 전환(트랜잭션) → ② 토스 호출(트랜잭션 밖) → ③ 결과 반영(...).
 * 클래스에 {@code @Transactional}을 달지 않는다. 토스 호출이 DB 트랜잭션 안에 들어가지 않게 경계를 직접 잡는다.
 */
```

```java
// ApprovingSweeper.java
/** APPROVING에 멈춘 결제(승인 처리 중 서버 종료 등)를 UNKNOWN으로 옮겨 바로 조회하게 한다(PAY-RECOVER-01). */
```

### 메서드 `/** */`: 호출하는 쪽이 알아야 할 조건

```java
// RefreshSessionRepository.java
/** 갱신 토큰 만료와 일반 로그아웃은 이미 발급된 접근 토큰의 유효 기간을 줄이지 않는다. */
public boolean isAccessActive(UUID memberId, UUID sessionId)
```

### 마이그레이션 SQL 주석

```sql
-- V11__managed_product.sql
-- 버전별 표시 정보. 주문 내역이 계속 참조하므로 상품을 숨기거나 삭제해도 지우지 않는다.
CREATE TABLE product_display_history (
```

### 설정 yml 주석

```yaml
# commercecore application.yml (local 프로필)
shoppinglive:
  outbox:
    relay:
      # 로컬에는 Debezium이 없어 SKU 가격·재고 이벤트도 일반 relay가 보낸다.
      excluded-topics: []
```

### 계약 `description`: 소비자가 지킬 약속

```yaml
# commercecore-service.yaml
/v1/internal/skus/{skuId}/stock-adjustments:
  post:
    description: 부호 있는 증감량을 가용 재고에 적용한다. 동일한 요청을 다시 보내면 증감량을 다시 적용한다.
```

```yaml
# analytics-behavior.yaml
eventId는 화면이 만든 UUID라 재전송해도 같다. 수집 API는 중복을 거르지 않고 그대로 보내므로
소비자는 eventId로 한 번만 센다.
```

다음은 계약에 쓰지 않는다: "SkuService가 비관적 잠금으로 처리한다"(우리 쪽 구현), "SKU 한 테이블로 묶은 이유"(ADR 0334에 쓸 내용).

### 테스트 이름: 수용 기준

```java
// PaymentCreateServiceTest.java
@DisplayName("[PAY-CREATE-02] 같은 orderRef가 있으면 재요청의 expiresAt이 지났어도 검사하지 않고 기존 결제를 200으로 돌려준다")
@DisplayName("[PAY-CREATE-03] 같은 orderRef에 금액이 다르면 409 AMOUNT_CONFLICT")
```

한 기준을 여러 테스트가 확인하면 같은 ID를 붙인다. 있던 ID는 바꾸지 않는다.

### ADR: 여러 곳에 걸친 결정

- ADR 0334: 가격과 재고를 SKU 한 테이블에 둔다. 별도 Price·Inventory 모듈로 나누는 안은 주문 처리에서 둘을 함께 잠가야 해 버렸다.
- ADR 0337-5: PG 결과를 모르면 실패로 바꾸지 않고 UNKNOWN으로 두고 조회로 확정한다.

### 용어집

- 일반 폐기 / 보안 폐기: 둘 다 갱신 토큰 묶음을 막는다. 보안 폐기는 이미 발급한 접근 토큰도 바로 거절한다.

### runbook

- 멈춘 환불: 찾기 → 판단 → 재개 → 확인. 사람이 실행하는 SQL과 판단 기준을 순서대로 쓰고, SQL은 테스트가 실제 DB에서 실행한다.

## 쓰지 않는 것

- 테이블·열 목록, 상태 전이 표, 스케줄 주기처럼 코드에 있는 사실
- 코드 클래스 목록이나 링크만 모은 문서
- "이 문서를 함께 고친다" 같은 관리용 문구
- 한 번만 필요한 질의응답과 진행 상황(PR이나 이슈에 남긴다)
