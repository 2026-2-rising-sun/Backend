# ADR 0529: 재입고는 표시를 남긴 뒤 배치로 보내고 이름은 Core가 Catalog에 묻는다

결정 상태: 채택
구현 상태: #529(#518 포함). Core [RestockBatch](../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/sku/event/RestockBatch.java)가 보내고, 형식은 [SKU 변경 계약](../../contracts/events/commerce-catalog-sku-changes.yaml)의 `SkuRestocked`가 원본이다.

## 문제

품절 옵션을 다시 살 수 있게 되면 신청한 회원에게 알려야 한다. 재고는 판매자 조정, 환불, 예약 해제로 늘어나고 모두 SKU 행을 잠근 트랜잭션에서 일어난다. 알림 문구에 쓸 상품·옵션 이름은 Catalog가 원본이라 Core에 없다.

## 결정과 대안

- 가용 재고가 0에서 양수로 바뀌면 그 트랜잭션에서는 SKU에 표시(`restock_pending`)만 남긴다. 60초마다 도는 배치가 표시된 SKU의 이름을 Catalog에서 받아 `SkuRestocked`를 outbox에 저장한다.
- 배치는 잠금 밖에서 Catalog를 부르고, SKU마다 짧은 트랜잭션에서 상태를 다시 확인한다. 그사이 재고가 다시 0이 됐거나 판매가 끝났으면 보내지 않는다.
- Catalog 호출이 실패하면 표시를 그대로 두고 다음 배치에서 다시 시도한다.
- 대안: 재고 변경 트랜잭션에서 바로 이벤트를 저장한다. 이름을 받으려면 재고 행을 잠근 채 Catalog를 불러야 해서, Catalog가 느리면 주문과 환불도 느려진다.
- 대안: Core가 SKU에 이름을 저장해 두고 이벤트에 싣는다. 이름 원본이 두 곳이 되고 이름이 바뀔 때마다 맞춰야 한다.
- 대안: 이름 없이 보내고 Notification이 Catalog를 조회한다. Notification이 Catalog에 의존하게 된다. 다른 알림은 모두 이벤트에 담긴 이름만 쓴다.

## 영향

- 재입고 알림은 최대 1분쯤 늦다.
- 재입고 시각보다 늦게 들어온 신청은 그 이벤트로 알리지 않고 다음 재입고를 기다린다.
- 기존 신청은 상품 기준이라 SKU로 옮길 수 없어 마이그레이션에서 지웠다.
