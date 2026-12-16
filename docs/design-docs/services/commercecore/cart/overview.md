# Cart 모듈 설계

상태: 장바구니 로직과 공개 API 구현 완료 · 회원 탈퇴 처리 미구현

[ERD](erd.md) · [결정 이유](../../../../adr/0332-cart-sku-boundary.md) · [API](api.md)

장바구니는 회원이 SKU별로 사고 싶은 수량을 보관한다. 담거나 수량을 바꿔도 재고를 예약하지 않는다. 재고는 주문에서 결제하기를 누를 때 예약한다.

예를 들어 티셔츠 2개로 주문을 만든 뒤 다른 기기에서 장바구니 수량을 3개로 바꿔도 주문 수량은 2개다. 그 주문의 결제가 성공하면 장바구니의 티셔츠 행은 수량과 관계없이 삭제된다.

## 공개 API

로그인한 일반 회원과 판매자가 본인 장바구니만 다룬다. 항목은 SKU ID로 구분한다. 요청과 응답 형식은 [API](api.md)에 있다.

| 요청 | 동작 | 거절 |
|---|---|---|
| `POST /v1/cart/items` | SKU를 담는다 | 이미 담은 SKU면 409 `ALREADY_IN_CART`, 없는 SKU면 404 |
| `GET /v1/cart/items` | 담은 SKU의 현재 가격·재고·상품 정보를 최근 담은 순서로 보여준다 | Catalog에서 상품 정보를 받지 못하면 503 |
| `PATCH /v1/cart/items/{skuId}` | 수량을 입력한 값으로 바꾼다 | 담지 않은 SKU면 404 |
| `DELETE /v1/cart/items/{skuId}` | 항목을 지운다 | 담지 않은 SKU면 404 |

이미 담은 SKU를 다시 담아도 수량을 더하지 않는다. 화면은 담기 대신 수량 조절과 삭제를 보여준다.

`CartDetailService`가 SKU의 가격·재고와 Catalog의 상품명·이미지·옵션을 합친다. Catalog 응답을 기다리는 동안에는 DB 트랜잭션을 열지 않는다. 상품 정보를 받지 못했을 때 이름 없는 목록을 보여주지 않고 조회 전체를 503으로 끝낸다.

| 항목 상태 | 뜻 |
|---|---|
| `ORDERABLE` | 주문할 수 있다 |
| `OUT_OF_STOCK` | 주문 가능한 재고가 담은 수량보다 적다 |
| `NOT_ORDERABLE` | 판매가 끝났거나 상품이 주문할 수 없는 상태다. Catalog에 없는 SKU는 상품 정보도 비어 있다 |

## CartService

장바구니 API와 Order가 같은 서비스를 사용한다.

| 메서드 | 동작 |
|---|---|
| `addItem(memberId, skuId, quantity)` | SKU가 있는지 확인하고 새 행을 추가한다. 이미 담은 SKU면 기존 수량을 유지하고 `DuplicateCartItemException`을 던진다 |
| `listItems(memberId)` | 본인 항목의 SKU ID와 수량을 최근 담은 순서로 반환한다 |
| `changeQuantity(memberId, skuId, quantity)` | 수량을 입력한 값으로 바꾼다. 본인 항목이 없으면 `CartItemNotFoundException`을 던진다 |
| `removeItem(memberId, skuId)` | 회원이 고른 항목 하나를 지운다. 본인 항목이 없으면 `CartItemNotFoundException`을 던진다 |
| `removeItems(memberId, skuIds)` | 본인 항목 중 지정한 SKU 행을 물리 삭제하고 삭제 건수를 반환한다 |

수량과 SKU ID는 양수여야 한다. 같은 SKU를 동시에 담으면 한 요청만 성공한다. `CartItemRepository.insertIfAbsent()`가 기본 키 충돌을 0건으로 반환하고 서비스가 이를 중복 오류로 바꾼다.

## 주문과 만나는 지점

| 시점 | 장바구니에서 일어나는 일 |
|---|---|
| 장바구니 주문 생성 | `OrderService`가 `listItems`로 목록을 읽어 선택한 SKU가 있는지, 요청 수량이 같은지 확인한다. 하나라도 다르면 주문을 만들지 않는다. 장바구니 행은 남는다 |
| 최초 `PAID` 전환 | `OrderPaymentService`가 `removeItems`로 구매한 SKU를 삭제한다 |
| 바로 구매, 주문 수정, 기한 만료, 늦은 승인 | 장바구니를 변경하지 않는다 |

장바구니 주문은 한 번에 SKU를 100개까지 선택할 수 있다.

### 동시에 변경될 때

- 주문 생성은 장바구니 행을 잠그지 않는다. 조회 전에 삭제됐으면 주문을 거절하고, 조회 뒤에 삭제되거나 수량이 바뀌면 확인한 수량으로 주문한다.
- 결제가 끝나기 전에 수량을 바꾸거나 지웠다가 다시 담은 행도 구매한 SKU면 삭제한다. 다른 SKU와 다른 회원의 행은 남는다.
- 회원이 이미 지운 SKU는 삭제 0건으로 처리하고 결제 확정을 계속한다.
- 장바구니 삭제는 주문의 `PAID` 전환, 재고 소비, 쿠폰 사용과 같은 트랜잭션이다. 하나라도 실패하면 함께 롤백한다.
- 같은 승인이 다시 도착하면 장바구니를 다시 지우지 않는다. 결제 성공 뒤 새로 담은 행은 남는다.

환불은 주문 품목을 기준으로 처리하므로 장바구니 행을 참조하지 않는다.

## 아직 연결하지 않은 부분

탈퇴한 회원의 장바구니를 지우는 처리가 없다.

## 근거

- API: [CartController](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/cart/controller/CartController.java) · [CartDetailService](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/cart/service/CartDetailService.java) · [CartApiPostgresTest](../../../../../services/commercecore-service/src/integrationTest/java/com/shoppinglive/commercecore/cart/controller/CartApiPostgresTest.java)
- 구현: [CartService](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/cart/service/CartService.java) · [CartItemRepository](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/cart/repository/CartItemRepository.java) · [OrderService](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/order/service/OrderService.java) · [OrderPaymentService](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/order/service/OrderPaymentService.java)
- 장바구니 테스트: [CartServiceTest](../../../../../services/commercecore-service/src/test/java/com/shoppinglive/commercecore/cart/service/CartServiceTest.java) · [CartPostgresTest](../../../../../services/commercecore-service/src/integrationTest/java/com/shoppinglive/commercecore/cart/service/CartPostgresTest.java)
- 주문 연결 테스트: [OrderPostgresTest](../../../../../services/commercecore-service/src/integrationTest/java/com/shoppinglive/commercecore/order/service/OrderPostgresTest.java) · [CouponPostgresTest](../../../../../services/commercecore-service/src/integrationTest/java/com/shoppinglive/commercecore/coupon/service/CouponPostgresTest.java)
- 이전 구조의 구현 기록: [#332 계획](../../../../worklog/plans/active/332-cart-module/README.md) · [#340 계획](../../../../worklog/plans/active/340-cart-sku-cleanup/README.md)
