# Catalog 동기화 수용 기준

상태: 완료
검증 방식: 혼합
검증: [현재 설계](../catalog-sync.md) · [Core 테스트](../../../../services/commercecore-service/src/integrationTest/java/com/shoppinglive/commercecore) · [Catalog 테스트](../../../../services/catalog-service/src/integrationTest/java/com/shoppinglive/catalog/product/event/SkuChangeEventKafkaTest.java) · [로컬 연결 기록](../../../worklog/2026-12-17-core-redesign.md)

## 수용 기준

- [x] 가격은 바뀔 때마다, 재고는 60초마다 최신 값만 Catalog에 전달한다.
- [x] 같은 값을 다시 받아도 결과가 같고, 같은 SKU의 값은 보낸 순서대로 반영한다.
- [x] 품절되거나 재입고되면 공개 목록과 검색의 품절 표시가 바뀐다.
- [x] 화면의 재고로 주문을 확정하지 않고 Core가 다시 확인한다.
- [x] 계약과 다른 메시지는 DLT로 보내고 다음 메시지를 처리한다.

근거: [2026-12-17 로컬 검증](../../../worklog/2026-12-17-core-redesign.md)
