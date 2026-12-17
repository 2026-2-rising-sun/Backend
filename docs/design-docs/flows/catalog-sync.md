# Catalog와 Core의 상품·가격·재고 흐름

상품 이름·사진·설명의 원본은 Catalog, 가격과 재고의 원본은 Core다. 화면에 보이는 가격과 재고는 Catalog가 가진 표시용 값이고, 주문 금액과 재고는 Core가 다시 확인한다.

## 주고받는 흐름

| 출발 | 도착 | 조건·처리 |
|---|---|---|
| 판매자 상품 등록 | Catalog | 상품과 SKU를 저장한다. Core 등록을 마칠 때까지 공개하지 않는다. |
| Catalog | Core SKU 등록 | 상품마다 SKU를 등록한다. 실패하면 1분마다 다시 보낸다. |
| 판매자 가격·재고 변경 | Core | Catalog가 본인 상품인지 확인하고 Core에 전달한다. |
| Core 가격 변경 | Kafka | 바뀔 때마다 SkuPriceChanged를 보낸다. |
| Core 재고 변경 | Kafka | 60초마다 바뀐 SKU의 최신 수량만 SkuInventorySnapshotChanged로 보낸다. |
| Kafka | Catalog 표시 값 | 받은 값으로 덮어쓴다. 재고가 0이 되거나 0에서 벗어나면 품절 여부와 검색을 바꾼다. |

토픽은 `commerce.catalog.sku-changes.v1` 하나이고 키는 `sku:{skuId}`다. 같은 SKU의 이벤트는 순서대로 도착한다. 계약 원본은 [commerce-catalog-sku-changes.yaml](../../../contracts/events/commerce-catalog-sku-changes.yaml)이다.

## 재고를 60초마다 모아 보내는 이유

인기 상품은 1분에도 여러 번 재고가 바뀐다. 매번 보내지 않고 [InventorySnapshotBatch](../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/sku/event/InventorySnapshotBatch.java)가 한 번에 최대 500개 SKU의 최신 수량만 저장한다. 그래서 화면의 재고와 품절 표시는 1분 남짓 늦을 수 있다. 이 시간은 보장값이 아니며 Kafka가 멈추면 더 늦어진다.

화면에 재고가 남아 보여도 실제로 없으면 결제하기에서 Core가 거절한다.

## 이벤트를 보내는 방법

Core는 업무 변경과 이벤트를 같은 트랜잭션의 Outbox에 저장한다. Kafka로 옮기는 방법은 환경마다 다르다.

| 환경 | 전달 |
|---|---|
| 로컬 프로필 | [공통 Outbox relay](../services/common-module/outbox.md)가 보낸다 |
| 그 밖의 환경 | relay는 이 토픽을 빼고, Debezium Connect가 Outbox 테이블을 읽어 보낸다 |

두 방법을 함께 켜면 같은 이벤트가 두 번 전달된다. 값이 현재 상태라 다시 받아도 결과는 같다.

## 이전 Core의 상품

이전 Core가 보내던 상품·판매·스냅샷 이벤트(`commerce.product-info.v1`, `commerce.sales-info.v1`, `commerce.catalog.snapshots.v1`)는 2026-12-13 재설계로 발행이 멈췄고, 계약과 Catalog의 수신 코드도 지웠다(#524). 이미 받은 이전 상품의 사본(`product`, `product_sales`)은 상세 조회용으로 남아 있지만 더는 갱신되지 않으며, 공개 목록에는 나오지 않는다.

[Catalog의 가격·재고 반영](../services/catalog/overview.md) · [SKU 모듈](../services/commercecore/sku/overview.md)
