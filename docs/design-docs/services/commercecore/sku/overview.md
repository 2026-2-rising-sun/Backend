# SKU 가격과 재고

SKU는 "블랙 / L"처럼 실제로 사고파는 단위다. Core는 SKU의 가격과 재고 원본만 가진다. 옵션 이름과 상품 정보는 Catalog가 가진다.

[API](../../../../../contracts/api/commercecore-service.yaml) · [ERD](erd.md) · [Catalog로 전달하는 흐름](../../../flows/catalog-sync.md)

## 하는 일

| 요청 | 처리 |
|---|---|
| 등록 | Catalog가 발급한 SKU ID로 저장한다. 같은 상품·판매자로 다시 보내면 성공으로 답하고 값은 바꾸지 않는다. 상품이나 판매자가 다르면 거절한다. |
| 가격 변경 | 판매자 본인 SKU만 바꾼다. 가격이 실제로 바뀌면 이벤트를 같은 트랜잭션에 저장한다. |
| 재고 변경 | 늘리거나 줄일 수량을 받는다. 같은 요청을 두 번 보내면 두 번 적용된다. |
| 판매 종료 | 새 주문을 막는다. 이미 예약한 주문의 결제는 막지 않는다. |

공개 화면의 요청은 Catalog가 받아 Core의 내부 API로 전달한다.

## 재고가 바뀌는 시점

재고는 주문할 수 있는 수량(available)과 결제를 기다리는 주문이 잡아 둔 수량(reserved)으로 나뉜다. 재고가 10개인 SKU를 2개 주문한 예다.

| 상황 | available | reserved |
|---|---|---|
| 주문서를 만들었을 때 | 10 | 0 |
| 결제하기를 눌렀을 때 | 8 | 2 |
| 결제가 확정됐을 때 | 8 | 0 |
| 결제하지 않고 만료됐을 때 | 10 | 0 |
| 결제 후 2개를 환불했을 때 | 10 | 0 |

재고를 바꿀 때는 SKU 행을 잠근다. 한 주문에 SKU가 여러 개면 ID 순서로 잠가 서로 기다리는 상황을 막는다.

구현: [SkuService](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/sku/service/SkuService.java) · [Sku](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/sku/entity/Sku.java) · [결정 배경](../../../../adr/0334-sku-price-inventory.md)
