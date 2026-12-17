# CommerceCore

가격, 재고, 쿠폰, 장바구니, 주문의 원본을 가진다. 상품 이름·사진·설명과 검색은 [Catalog](../catalog/overview.md)가, 결제와 환불 실행은 [Payment](../payment/overview.md)가 맡는다. 다른 서비스와는 ID만 주고받으며 DB를 공유하거나 FK로 연결하지 않는다.

| 모듈 | 하는 일 | 설명 | 데이터 모델 | API |
|---|---|---|---|---|
| SKU | 판매 단위의 가격과 재고 | [설명](sku/overview.md) | [ERD](sku/erd.md) | [계약 YAML](../../../../contracts/api/commercecore-service.yaml) |
| Cart | 회원별 SKU와 수량 | [설명](cart/overview.md) | [ERD](cart/erd.md) | [계약 YAML](../../../../contracts/api/commercecore-service.yaml) |
| Coupon | 쿠폰 등록·받기·사용 | [ERD에서 함께 설명](coupon/erd.md) | [ERD](coupon/erd.md) | [계약 YAML](../../../../contracts/api/commercecore-service.yaml) |
| Order | 주문서, 결제, 고객 환불 | [설명](order/overview.md) | [ERD](order/erd.md) | [계약 YAML](../../../../contracts/api/commercecore-service.yaml) |

[전체 테이블 관계](erd.md) · API 원본은 [CommerceCore OpenAPI](../../../../contracts/api/commercecore-service.yaml)다.

## 다른 서비스와 주고받는 것

| 상대 | 방식 | 내용 |
|---|---|---|
| Catalog → Core | HTTP | SKU 등록, 가격·재고 변경, 판매 종료, 쿠폰 표시 정보 조회 |
| Core → Catalog | HTTP | 주문할 수 있는 상품인지 확인, 주문 당시 버전의 이름·사진 조회 |
| Core → Catalog | 이벤트 | 바뀐 [가격·재고](../../flows/catalog-sync.md), 쿠폰 표시 정보 |
| Core → Payment | HTTP | [결제 생성, 결제창, 승인, 결과 조회](../../flows/order-payment.md) |
| Core ↔ Payment | 이벤트 | [환불 요청과 결과](../../flows/refund.md) |
| Core → Member | HTTP | 로그인 세션 확인 |

Notification이 받던 판매 상태와 주문·결제 이벤트는 새 Core가 보내지 않는다. 재입고 알림과 주문·결제 알림은 연결 방법을 따로 정한 뒤 다시 잇는다.

[Java 구현](../../../../services/commercecore-service/src/main/java) · [마이그레이션](../../../../services/commercecore-service/src/main/resources/db)
