# 설계 결정

| ADR | 내용 | 상태 |
|---|---|---|
| [0001](0001-document-harness.md) | 행동 기준·현재 지식·실행 기록 연결 | 채택 |
| [0002](0002-document-layout.md) | 흐름·서비스 설계·결정·실행 기록으로 문서 구성 | 채택 |
| [0331](0331-order-snapshot-lifecycle.md) | 주문서 생성 시점의 주문·스냅샷·재고 선점 | 채택 |
| [0332](0332-cart-sku-boundary.md) | Cart의 SKU 조작 단위와 결제 성공 후 정리 | 채택 |
| [0333](0333-product-sku-boundary.md) | Product 표현 정보와 전체 판매 제어 | 대체됨(Catalog로 이동) |
| [0334](0334-sku-price-inventory.md) | SKU 한 테이블에서 가격·재고 관리 | 채택 |
| [0337-1](0337-1-commerce-relay-internal-api.md) | 결제는 Commerce를 거치는 내부 API로만 받음 | 채택 |
| [0337-2](0337-2-payment-replacement.md) | 기존 결제 구현을 호환 없이 교체 | 채택 |
| [0337-3](0337-3-payment-result-delivery.md) | 결제 결과는 outbox 이벤트로, 판단은 Commerce | 채택 |
| [0337-4](0337-4-ledger-double-entry.md) | 원장 복식 분개 | 채택 |
| [0337-5](0337-5-pg-timeout-and-unknown.md) | PG 결과 불명은 UNKNOWN으로 두고 조회로 확정 | 채택 |
| [0337-6](0337-6-pg-circuit-breaker-routing.md) | PG별 서킷 브레이커와 2차 PG 라우팅 | 채택 |
| [0372](0372-product-bundle-registration.md) | 상품 통합 등록의 DB 원자성과 파일 복구 | 대체됨(Catalog 등록) |
| [0482](0482-copy-ab-assignment.md) | 상품 카드 문구 A/B 배정 | 초안 |
| [0484](0484-coupon-holdout.md) | 쿠폰 비교군 지정 | 보류 |
