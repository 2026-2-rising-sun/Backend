# Cart 모듈 ERD

상태: 구현 완료

[HTML 관계도](erd.html) · [Cart 설계](overview.md) · [결정 이유](../../../../adr/0332-cart-sku-boundary.md)

`cart_item`은 회원이 사고 싶은 SKU와 수량을 한 행에 저장한다. 같은 회원이 같은 SKU를 두 번 담을 수 없으므로 `(member_id, sku_id)`가 기본 키다.

## 관계

| 출발 | 도착 | 관계 |
|---|---|---|
| Member 회원 ID | cart_item.member_id | 회원 1 : 장바구니 항목 N. 다른 서비스의 ID이며 FK 없음 |
| sku.sku_id | cart_item.sku_id | SKU 1 : 장바구니 항목 N. 담을 때 앱에서 SKU 존재를 확인하며 FK 없음 |

주문과 장바구니 행을 잇는 참조는 없다. `orders.is_cart_order`가 장바구니에서 시작한 주문인지 나타내고, 구매 수량은 `order_item.quantity`에 따로 저장한다.

## cart_item

| 필드 | 타입·제약 | 의미 |
|---|---|---|
| member_id | VARCHAR(36) NOT NULL, PK | 회원 UUID. 소문자 표기만 허용하는 CHECK가 있다 |
| sku_id | BIGINT NOT NULL, PK | 담은 SKU |
| quantity | INTEGER NOT NULL | 희망 수량. 양수 검사는 앱에서 한다 |
| created_at | TIMESTAMPTZ NOT NULL | 담은 시각. 목록을 최신순으로 정렬할 때 사용한다 |
| updated_at | TIMESTAMPTZ NOT NULL | 마지막 수량 변경 시각 |

상품 ID, 가격, 재고, 선택 여부, 주문 상태, 삭제 표시는 저장하지 않는다.

## 마이그레이션

1. `V2026121302`가 대리 키 `id`와 `(member_id, sku_id)` 유일 제약으로 테이블을 만든다.
2. `V2026121306`이 회원 ID를 소문자로 바꾸고 UUID 형식 CHECK를 추가한다. 변환 중 키가 충돌하면 전체를 롤백한다.
3. `V2026121307`이 `id`와 유일 제약을 제거하고 `(member_id, sku_id)`를 기본 키로 바꾼다.

## 근거

- 엔티티: [CartItem](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/cart/entity/CartItem.java) · [CartItemKey](../../../../../services/commercecore-service/src/main/java/com/shoppinglive/commercecore/cart/entity/CartItemKey.java)
- DDL: [V2026121302](../../../../../services/commercecore-service/src/main/resources/db/migration/V2026121302__cart_item.sql) · [V2026121306](../../../../../services/commercecore-service/src/main/resources/db/migration/V2026121306__canonical_member_ids.sql) · [V2026121307](../../../../../services/commercecore-service/src/main/resources/db/migration/V2026121307__cart_item_composite_key.sql)
- 스키마 검사: [CartPostgresTest](../../../../../services/commercecore-service/src/integrationTest/java/com/shoppinglive/commercecore/cart/service/CartPostgresTest.java)
