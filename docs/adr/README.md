# 설계 결정

| ADR | 내용 | 상태 |
|---|---|---|
| [0001](0001-document-harness.md) | 행동 기준·현재 지식·실행 기록 연결 | 채택(HTML 부분 정정) |
| [0002](0002-document-layout.md) | 흐름·서비스 설계·결정·실행 기록으로 문서 구성 | 대체됨(0003) |
| [0003](0003-document-placement.md) | 현재 동작은 코드에, 문서는 기능별 위치에 | 채택(spec 삭제는 0549로 대체) |
| [0331](0331-order-snapshot-lifecycle.md) | 주문 스냅샷과 결제 시점 예약 | 채택 |
| [0332](0332-cart-sku-boundary.md) | 장바구니 회원·SKU 구분과 결제 성공 후 정리 | 채택 |
| [0333](0333-product-sku-boundary.md) | Product 표현 정보와 전체 판매 제어 | 대체됨(Catalog로 이동) |
| [0334](0334-sku-price-inventory.md) | SKU 한 테이블에서 가격·재고 관리 | 채택 |
| [0337-1](0337-1-commerce-relay-internal-api.md) | 결제는 Commerce를 거치는 내부 API로만 받음 | 채택 |
| [0337-2](0337-2-payment-replacement.md) | 기존 결제 구현을 호환 없이 교체 | 채택 |
| [0337-3](0337-3-payment-result-delivery.md) | 결제 결과는 outbox 이벤트로, 판단은 Commerce | 채택 |
| [0337-4](0337-4-ledger-double-entry.md) | 원장 복식 분개 | 채택 |
| [0337-5](0337-5-pg-timeout-and-unknown.md) | PG 결과 불명은 UNKNOWN으로 두고 조회로 확정 | 채택 |
| [0337-6](0337-6-pg-circuit-breaker-routing.md) | PG별 서킷 브레이커와 2차 PG 라우팅 | 채택 |
| [0478](0478-behavior-log-storage.md) | 행동 로그는 Catalog outbox에 남기고 CDC로 전달 | 대체됨(0530-1) |
| [0530-1](0530-1-behavior-direct-kafka.md) | 행동 기록은 Analytics가 받아 Kafka로 바로 전달 | 채택 |
| [0530-2](0530-2-metrics-in-clickhouse.md) | 지표는 ClickHouse가 계산하고 Analytics는 조회만 | 채택 |
| [0482](0482-copy-ab-assignment.md) | 상품 카드 문구 A/B 배정 | 채택 |
| [0529](0529-restock-batch.md) | 재입고는 표시 후 배치로 보내고 이름은 Core가 Catalog에 조회 | 채택 |
| [0549](0549-keep-finished-specs.md) | 구현이 끝난 spec은 지우지 않고 다음 작업에서 참고 | 채택 |
| [0551-1](0551-1-coupon-claim-queue.md) | 쿠폰 받기는 Redis 수량 게이트를 거쳐 Kafka로 비동기 접수 | 채택 |
| [0551-2](0551-2-coupon-claim-message-key.md) | 쿠폰 받기 메시지 키는 회원 ID, 파티션은 직접 증설 | 채택 |
