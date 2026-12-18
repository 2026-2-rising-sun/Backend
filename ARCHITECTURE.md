# Backend 아키텍처

기준: 2026-12-17 CommerceCore·Catalog 재설계 코드. 로컬에서 서비스를 함께 실행해 확인했고 운영 배포와 실제 토스는 확인하지 않았다([기술부채](docs/tech-debt.md)).

[프로젝트 소개](README.md) · [결정 기록](docs/adr/README.md) · [용어](docs/glossary.md) · [문서 지도](docs/README.md)

## 모듈과 데이터 소유권

| 모듈 | 소유 책임 | 경계 |
|---|---|---|
| Member | 회원·자격증명·접근/갱신 세션 | 다른 서비스는 Member의 세션 확인 계약을 사용한다. |
| CommerceCore | SKU 가격·재고, 쿠폰, 장바구니, 주문, 환불 접수와 결과 반영 | 거래 금액과 재고는 Core가 최종 확인한다. |
| Payment | 결제 생성·토스 승인·UNKNOWN 복구·만료·원장 분개·결과 Outbox·환불과 시스템 보상 실행 | Core의 영속 전달 ID를 사용하되 독립 DB를 소유한다. |
| Catalog | 상품 이름·사진·설명과 버전별 이력, 공개 목록·검색, 표시용 가격·재고·쿠폰 | 가격·재고·쿠폰의 원본은 Core다. |
| Analytics | 구매자 행동 기록 수집, 판매자 지표 조회 | DB가 없다. 저장과 지표 정의는 ClickHouse가 맡는다. |
| Live | 방송·상품 연결·프로모션·채팅·좋아요·시청 연결 | Redis Pub/Sub은 Live 인스턴스 간 SSE 전달에 사용한다. |
| Notification | 알림·구독·이벤트 중복 방지·방송 일정 사본 | 소비한 이벤트로 본인 알림함을 구성한다. |
| common-module | 응답·인증·추적·감사·공통 Outbox 구현 | 독립 서비스/DB가 아니다. 업무 정책을 편의상 공통화하지 않는다. |

모듈 등록의 원본은 [settings.gradle.kts](settings.gradle.kts), 계약은 [OpenAPI](contracts/api)와 [이벤트](contracts/events)다. 서비스 사이 DB JOIN·FK와 Java 구현 참조를 만들지 않는다. 공통 모듈에서 서비스 구현으로 역의존하지 않는다.

## 레이어와 통신 방향

서비스 내부는 업무 도메인 아래 Controller → Service → Repository/Entity, 외부 호출은 대상별 Client로 구성한다. 트랜잭션·멱등성·잠금·복구 경계는 실제 서비스 코드에서 확인한다.

- Core → Payment: 결제 생성·결제창·승인·결과 조회는 HTTP로 요청한다. 환불은 Kafka 요청(`commerce.refund.requests.v1`)과 결과(`payment.refund.results.v1`)로 주고받는다. 주문번호로만 연결한다.
- Core → Catalog: 바뀐 가격은 바로, 재고는 60초마다 모아 `commerce.catalog.sku-changes.v1`로 보낸다. 로컬은 Outbox relay가, 그 밖의 환경은 Debezium Connect가 전달한다. 쿠폰 표시 정보도 이벤트로 보낸다.
- Catalog의 가격·재고는 조금 늦을 수 있는 표시용 값이다. 주문할 때 Core가 실제 가격과 재고를 확인한다.
- Live → Core/Member: 이전 상품·판매 API에 맞춰져 있어 새 Core와는 연결되지 않는다. 일반 로컬 실행에서는 Live를 띄우지 않는다.
- Catalog → Core: 판매자가 등록한 상품의 SKU를 등록하고, 상품을 삭제하면 판매를 끝낸다. 실패하면 1분마다 다시 보낸다. 판매자의 가격·재고 변경도 전달한다. Core → Catalog: 주문할 수 있는 상품인지와 주문 당시 버전의 이름·사진을 조회한다.
- Catalog/Core/Live/Notification → Member: 접근 세션 활성 상태 확인.
- Core → Notification: 주문(`commerce.orders.v1`)·쿠폰·재입고 이벤트로 결제·환불·쿠폰·재입고 알림을 만든다. Live → Notification: 방송 이벤트.

흐름 그림: [서비스 간 이벤트](docs/assets/diagrams/svg/event-topics-target.svg) · [상품 등록과 가격·재고](docs/assets/diagrams/svg/product-sku.svg) · [주문·결제](docs/assets/diagrams/svg/order-payment-success.svg) · [환불](docs/assets/diagrams/svg/refund-success.svg). 노드를 눌러 세부를 보려면 [탐색용 HTML](docs/assets/diagrams/html)을 연다.

## 외부 환경과 복구

각 서비스의 PostgreSQL 스키마는 Flyway와 엔티티가 설명한다. Payment는 `db/payment-migration/`, 다른 서비스는 `db/migration/`를 사용한다. Outbox는 DB 상태와 발행 요청을 같은 트랜잭션에 저장하지만 브로커 전달·소비 반영까지 한 번에 보장하는 것은 아니다.

결제 PG 어댑터는 토스페이먼츠를 대상으로 한다. Payment는 `commerce.refund.requests.v1`을 소비해 토스 취소를 실행하고 `payment.refund.results.v1`으로 결과를 보낸다(이슈 #385·#370·#386). 실제 PG 환불은 토스 테스트 환경 확인(#367)까지이고 운영은 미확인이다. UNKNOWN은 확정 실패와 구분한다. IVS 로컬 stub과 실제 어댑터, H2·PostgreSQL, EmbeddedKafka·외부 Kafka의 검증을 분리한다. [실행 조건](docs/guides/tooling.md)을 따른다.

## 주문 기한

결제하기를 누르면 결제 기한 안에 승인을 요청해야 하고, 승인을 요청하면 정해진 시간 동안 결과를 확인한다. 끝까지 결과를 모르면 주문을 만료하고 Payment에 확인과 환불을 맡긴다. 기한 값과 주문 상태는 [Core API](contracts/api/commercecore-service.yaml), 결정 이유는 [ADR 0331](docs/adr/0331-order-snapshot-lifecycle.md)과 [ADR 0337-5](docs/adr/0337-5-pg-timeout-and-unknown.md)에 있다.
