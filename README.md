# ShoppingLive

**방송 시청부터 상품 구매까지 연결하는 라이브 커머스 백엔드**

판매자는 상품을 옵션(SKU)별 가격·재고와 함께 등록하고 쿠폰을 발급합니다. 사용자는 상품을 검색해 장바구니에 담고 쿠폰을 적용해 주문·결제하며, 결제한 주문을 환불할 수 있습니다.

회원, 상품 정보, 가격·재고·거래, 결제 실행, 방송, 알림의 책임을 6개 Spring Boot 서비스로 나눴습니다. 방송(Live) 코드는 남아 있지만 지금 범위에서 빠져 새 CommerceCore와 연결하지 않았습니다. 서비스별 데이터를 PostgreSQL의 독립된 데이터베이스에 저장하며, 필요한 조회는 HTTP로 요청하고 변경 정보는 Kafka 이벤트로 전달합니다.

## 아키텍처

![6개 서비스의 책임과 독립 데이터베이스](docs/assets/architecture/backend-architecture.png)

각 서비스는 자신의 데이터를 소유하고 API와 이벤트로 협력합니다. 상품 이름·사진·설명과 버전 이력, 공개 목록·검색은 Catalog가, SKU 가격·재고·쿠폰·장바구니·주문과 환불 접수는 CommerceCore가, 결제·환불 실행과 토스 연동·결과 복구는 Payment가 담당합니다. 공통 응답, 인증 검증, 요청 추적, JPA 감사와 Outbox 구현은 `common-module`에서 공유합니다.

## 서비스 간 통신

![HTTP·Kafka·Redis Pub/Sub과 SSE 통신 흐름](docs/assets/architecture/service-communication.png)

| 방식 | 주요 흐름 |
|---|---|
| HTTP | CommerceCore → Payment 결제 생성·결제창·승인·결과 조회. Catalog → CommerceCore SKU 등록·가격·재고 변경·판매 종료와 쿠폰 대조. CommerceCore → Catalog 주문 가능 여부와 주문 당시 버전의 이름·사진 조회 |
| 인증 확인 | Catalog·CommerceCore·Live·Notification → Member 세션 활성 상태 확인 |
| Kafka | CommerceCore SKU 가격·재고 변경 → Catalog 표시용 값. CommerceCore 쿠폰 → Catalog·Notification. CommerceCore 환불 요청 → Payment, Payment 환불 결과 → CommerceCore. Live 방송 → Notification. Catalog 행동 기록 → 분석 저장소(Infra) |
| Redis Pub/Sub + SSE | Live 인스턴스 사이에서 채팅·방송 상태를 중계하고 시청자 연결에 실시간 전달 |

이벤트는 상태 변경과 Outbox 기록을 같은 트랜잭션에 저장한 뒤 전달합니다. SKU 변경은 로컬에서는 Outbox relay가, 그 밖의 환경에서는 Debezium이 보냅니다. 새 CommerceCore는 판매 상태와 주문·결제 이벤트를 보내지 않아 재입고·결제 알림은 아직 연결되지 않았습니다.

## 주요 기능

| 서비스 | 책임 | 구현된 기능 |
|---|---|---|
| [Member](services/member-service) | 회원·인증·세션 | 회원가입, 로그인, JWT 발급, Refresh Token 교체, 로그아웃, 회원정보 수정·탈퇴, 세션 폐기·확인 |
| [Catalog](services/catalog-service) | 상품 정보 원본 | 판매자 상품 등록·수정·삭제와 버전 이력, 상품 사진, 공개 목록·검색·상세·구매 진입 확인, 상품별 쿠폰 조회, 홈 배너, 상품 문구 A/B 배정, 행동 기록 |
| [CommerceCore](services/commercecore-service) | 가격·재고·거래 원본 | SKU 가격·재고, 장바구니, 쿠폰 발급·수령, 주문서와 결제 중계, 환불 접수와 결과 반영 |
| [Payment](services/payment-service) | 결제·환불 실행 | 토스 승인, UNKNOWN 조회 복구·만료, 복식 원장 분개, 결과 Outbox, Kafka로 받은 환불·시스템 보상 실행 |
| [Live](services/live-service) | 방송·실시간 참여 (범위 제외) | 방송 등록·시작·종료, 방송 상품 연결·정렬, 프로모션, 채팅, 좋아요, SSE. 새 CommerceCore와 연결하지 않음 |
| [Notification](services/notification-service) | 내 알림함 | 커서 기반 알림 목록, 안 읽은 알림 개수, 읽음·전체 읽음, 방송 알림 구독, 재입고 알림 신청(판매 상태 이벤트가 없어 지금은 동작하지 않음) |

결제는 토스페이먼츠로 승인합니다(테스트 키로 확인). 환불은 CommerceCore의 Kafka 요청을 받아 Payment가 토스 취소로 실행합니다(실제 PG는 테스트 환경까지 확인). 실제 PG의 운영 연동은 확인하지 않았습니다. Notification은 이벤트 수신과 중복 방지로 알림을 생성하고 본인 알림함 API를 제공합니다.

## 기술 스택

| 구분 | 기술 | 사용 목적 |
|---|---|---|
| 언어·프레임워크 | Java 21, Spring Boot 3.5, Spring MVC | 도메인별 HTTP API와 애플리케이션 구성 |
| 데이터 | PostgreSQL 16, Spring Data JPA, JDBC | 업무 상태 저장, 잠금과 조건부 갱신 |
| 스키마 | Flyway | 서비스별 데이터베이스 마이그레이션 |
| 인증 | Spring Security, JWT | 사용자 인증·권한과 서비스 간 접근 제어 |
| 메시징 | Apache Kafka, Debezium | SKU 가격·재고·쿠폰·환불·방송 이벤트 전달 |
| 검색 | Elasticsearch | 공개 상품 목록·검색 |
| 실시간 통신 | Redis Pub/Sub, SSE | Live 인스턴스 간 이벤트 중계와 시청자 전달 |
| 외부 호출 | RestClient, Resilience4j | 서비스 간 조회, 선택적 재시도·회로 차단 |
| 계약·문서 | OpenAPI, AsyncAPI | API·이벤트 계약 관리 |
| 빌드·검증 | Gradle 멀티 모듈, JUnit 5, H2, Spotless, GitHub Actions | 빌드, 테스트, 포맷 검사와 CI |
| 개발 인프라 | Docker Compose, Kubernetes 개발 매니페스트 | PostgreSQL·Redis·Kafka와 서비스 실행 구성 |

## 주요 설계

### 재시도와 동시 요청을 고려한 주문·재고 처리

주문서 생성은 회원과 멱등 키(`X-Idempotency-Key`)로 기존 주문서를 찾아 재요청을 처리합니다. 주문서는 재고와 쿠폰을 잡지 않고, 결제하기를 누를 때 금액을 다시 확인한 뒤 재고와 쿠폰을 10분 동안 예약합니다. 승인되면 예약한 재고를 차감하고 쿠폰을 사용 처리하며, 기한이 지나면 예약을 풉니다.

### 결제·환불의 불확실한 결과 재확인

CommerceCore는 주문서 결제를 Payment 내부 HTTP API(결제 생성·결제창·승인)로 중계하고, 주문번호로만 연결합니다. 승인 응답을 받지 못하면 실패로 바꾸지 않고 15초마다 Payment에 저장된 결과를 조회합니다. 5분이 지나도 모르면 주문을 만료하고 시스템 보상을 요청해, 실제로 결제됐다면 Payment가 환불합니다. Payment는 결과를 모르는 승인을 토스에 다시 조회해 확정합니다. 환불은 Core가 접수하고 Payment가 실행하며, 결과는 이벤트로 돌려받아 주문·재고·쿠폰에 반영합니다.

### JWT와 서버 세션 상태를 함께 확인하는 인증

각 서비스가 JWT 서명을 검증한 뒤 Member에 세션 활성 상태를 확인합니다. 로그아웃·세션 폐기 이후의 토큰 사용을 차단하며, 내부 API는 호출 서비스별 `X-Service-Token`으로 구분합니다.

### 조회용 사본과 이벤트 발행 경계

Catalog는 Core의 SKU 가격·재고를 표시용 값으로 받아 둡니다. SKU별로 같은 키를 써서 받은 순서대로 덮어쓰고, 주문할 때 Core가 실제 값을 다시 확인합니다. 쿠폰 표시 정보는 저장된 값보다 큰 `snapshotVersion`만 반영해 중복·역순 이벤트가 최신 값을 덮지 않게 합니다.

### 여러 Live 인스턴스에서 실시간 이벤트 전달 (범위 제외)

채팅과 방송 종료 이벤트를 Redis Pub/Sub으로 중계하고 각 Live 인스턴스가 자신에게 연결된 시청자에게 SSE로 전달합니다. 채팅 내역과 좋아요 상태는 PostgreSQL에 저장하며, 좋아요 합계는 주기적으로 변경분을 전달합니다.

## API · 문서

- [서비스 로컬 실행](scripts/local/README.md): Infra 공통 미들웨어 연결, 인증정보와 HTTP 실행 명령.
- [Backend 팀 하네스](docs/README.md): AI 작업 지침·모듈별 ERD와 업무 설명·판단과 실행 기록.
- [아키텍처](ARCHITECTURE.md) · [모듈 문서](docs/design-docs/README.md) · [문서 지도](docs/README.md).

API 문서 원본은 [서비스별 OpenAPI YAML](contracts/api)입니다. Apidog·Postman에 서비스 YAML을 가져와 API를 확인하고 호출하거나, curl로 직접 요청합니다. YAML의 `servers`에 서비스별 로컬 주소가 정의되어 있습니다.

서비스 YAML이 `common.yaml`을 참조하므로 가져올 때 함께 제공하거나 도구의 외부 참조 해석 기능을 사용합니다. 인증이 필요한 API는 계약에 따라 `Authorization: Bearer <JWT>` 또는 `X-Service-Token` 헤더를 보냅니다.

- [이벤트 계약](contracts/events): Kafka 이벤트의 AsyncAPI YAML 원본.
- [Infra 저장소](https://github.com/2026-2-rising-sun/Infra): 로컬 미들웨어와 Kubernetes 개발 환경 구성.
- [팀 프로젝트 문서](https://app.notion.com/p/3e9226545d1581989a9edefd9da775c4): 기능명세·ERD·설계·협업 문서.
