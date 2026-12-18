package com.shoppinglive.catalog.product.dto;

import com.shoppinglive.catalog.client.commercecore.SalesDisplayStatus;
import com.shoppinglive.catalog.product.entity.DeliveryType;
import com.shoppinglive.catalog.product.entity.ProductCategory;

/**
 * 공개 목록 한 줄.
 *
 * @param mainImageUrl 조회 시점에 만든 URL (DB 에 저장하지 않는다)
 * @param price Commerce 판매정보의 표시 가격. 주문 시점에 Commerce 가 다시 확정한다
 * @param available 결제 대기 예약분을 제외한 주문 가능 재고
 * @param salesStatus ON_SALE 또는 SOLD_OUT
 * @param purchasable ON_SALE 이고 주문 가능 재고가 남았을 때만 true (공개 상세와 같은 규칙). 품절 상품도 노출하되 구매 버튼만 막고, 재고 0 인
 *     판매중 상품이 목록에서만 구매 가능해 보이지 않게 한다
 * @param brandName 브랜드명(판매자명). 모르면 null
 * @param originalPrice 할인 전 원래 가격 (원). 모르면 null 이고 화면은 세일 문구를 숨긴다
 * @param freeShipping 무료배송 여부. 모르면 null 이고 화면은 무료배송 문구를 숨긴다
 * @param deliveryType 배송 유형 (DAWN, TODAY). 모르면 null 이고 화면은 배송 유형 문구를 숨긴다
 */
public record PublicProductItemResponse(
        Long productId,
        String name,
        String mainImageUrl,
        long price,
        int available,
        SalesDisplayStatus salesStatus,
        boolean purchasable,
        ProductCategory category,
        String brandName,
        Long originalPrice,
        Boolean freeShipping,
        DeliveryType deliveryType) {}
