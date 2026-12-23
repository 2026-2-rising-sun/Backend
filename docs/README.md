# Backend 문서 지도

문서 위치와 작성·갱신 기준을 찾는 진입점이다. 무엇을 어디에 쓸지는 [기록 위치 기준](guides/documentation.md)을 따른다.

| 보고 싶은 것 | 위치 |
|---|---|
| 서비스 경계와 원본 소유 | [아키텍처](../ARCHITECTURE.md) |
| API·이벤트 약속 | `contracts/api/`, `contracts/events/` |
| 중요한 결정과 대안 | [ADR 목록](adr/README.md) |
| 무엇을 어디에 쓸지 | [기록 위치 기준](guides/documentation.md) |
| 작업·코드·테스트 기준 | [작업 절차](guides/workflow.md), [코드](guides/code.md), [테스트](guides/tests.md), [계약](guides/contracts.md), [도구](guides/tooling.md), [작성](guides/writing.md) |
| 흐름 그림 | [SVG](assets/diagrams/svg), [탐색용 HTML](assets/diagrams/html) |
| 업무 용어 | [용어집](glossary.md) |
| 사람이 실행하는 절차 | [멈춘 환불](runbooks/payment-stuck-refund.md), [이벤트 DLT](runbooks/kafka-dlt.md), [검색 인덱스 되돌리기](runbooks/catalog-search-alias-rollback.md) |
| 다시 비교할 측정 | [쿠폰 받기 부하 측정](reports/2026-12-19-coupon-claim-load.md) |
| 알고도 미룬 한계 | [기술부채](tech-debt.md) |
| 로컬 미들웨어·앱·테스트 연결 | [실행 명령](../scripts/local/README.md), [도구](guides/tooling.md#postgresqlredis-환경) |

## 전체 구조

```text
docs/
├── README.md
├── adr/                         # 결정과 이유
├── guides/                      # 작업 지침
├── templates/                   # 작성 양식
├── assets/                      # 흐름 그림(SVG와 탐색용 HTML)
├── runbooks/                    # 사람이 실행하는 절차
├── specs/                       # 구현 전 합의(Spec Kit, 구현 뒤에도 남김)
├── reports/                     # 다시 비교할 측정
├── glossary.md                  # 업무 용어
└── tech-debt.md                 # 알고도 미룬 한계
```

`specs/<이슈번호>-<slug>/`는 [Spec Kit](guides/documentation.md#specs-쓰는-법)으로 만들고, 다시 비교할 측정은 `reports/`에 날짜별로 쓴다. 각 위치의 역할은 [기록 위치 기준](guides/documentation.md#위치별-역할)에 있다. 이전 `design-docs/`·`worklog/` 내용은 [ADR 0003](adr/0003-document-placement.md)에 따라 옮긴 뒤 지웠고 git 이력에 있다.

## 원본과 형식

- 모든 문서는 MD 한 파일로 작성한다. HTML 사본이나 생성 문서를 저장소에 두지 않는다. 예외로 구조·흐름 그림은 README에 쓰는 SVG를 `assets/diagrams/svg/`에, 같은 그림의 탐색용 HTML을 `assets/diagrams/html/`에 둔다.
- API·이벤트는 `contracts/api/`, `contracts/events/` YAML이 원본이다. 문서는 경로·필드를 복사하지 않고 계약을 링크한다.
- 전체 서비스 경계는 [아키텍처](../ARCHITECTURE.md)에서 관리한다. 단순 화면 확인 캡처는 저장소에 상시 보관하지 않는다.

## 기록 작성 조건

[기록 위치 기준](guides/documentation.md)을 따른다. 현재 동작은 코드·주석·계약에 두고 MD로 다시 설명하지 않는다. 결정은 ADR, 한 번 확인한 검증은 PR, 다시 비교할 측정은 reports, 사람이 실행하는 절차는 runbooks에 쓴다. 단순 질의응답은 따로 기록하지 않는다.

## 작성·갱신·완료

1. [기록 위치 기준](guides/documentation.md#정하는-순서)으로 위치를 정하고, 기존 원본이 있으면 그곳을 고친다.
2. 서비스 사이의 약속이 바뀌면 계약을, 서비스 경계가 바뀌면 아키텍처와 흐름 그림을, 결정이 바뀌면 ADR을 같은 변경에서 고친다.
3. 수용 기준은 구현 전에 이슈나 spec에서 합의하고, 구현 뒤에는 테스트 이름에 남긴다. 한 기준을 여러 테스트가 확인하면 `@DisplayName`에 같은 ID(예: `[PAY-CREATE-03]`)를 붙인다. 별도 요구사항 문서는 두지 않는다.
4. ADR 채택과 구현 완료를 구분한다. 실행 결과·실패·미실행은 PR에 남긴다.
5. 변경에 선택된 문서 검사를 실행한다.
6. spec은 지우지 않는다. 마지막 구현 PR에서 상태를 구현 완료로 바꾸고, 남길 결정은 ADR로, 미완료 범위는 이슈로 옮긴다. 이후 같은 영역의 작업은 이 spec을 먼저 읽는다.

## 자동 검사와 사람의 검토

문서 검사는 로컬 링크와 앵커를 확인한다. 검사 통과가 코드와의 의미 일치나 실제 DB·브로커·PG 실행을 증명하지는 않는다. 화면과 내용은 별도로 검토한다. 훅·가드·MCP는 현재 연결하지 않았다.
