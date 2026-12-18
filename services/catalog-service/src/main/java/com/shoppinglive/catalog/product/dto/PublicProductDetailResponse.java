package com.shoppinglive.catalog.product.dto;

import com.shoppinglive.catalog.client.commercecore.SalesDisplayStatus;
import com.shoppinglive.catalog.product.entity.DeliveryType;
import com.shoppinglive.catalog.product.entity.ProductCategory;
import java.util.List;

/**
 * 공개 상품 상세 응답. 가격·재고는 조회 시점 스냅샷이며 주문 생성 때 Commerce 가 다시 확정한다.
 *
 * @param version 주문할 때 skuId와 함께 보내는 상품 버전. 이전 Core 상품은 null 이고 새 주문을 만들 수 없다
 * @param price 대표 단가 (원). 고른 옵션의 가격은 skus 에 있다
 * @param available 지연된 조회 사본의 예약 제외 재고. 실제 구매 가능 수량이나 구매 성공을 보장하지 않는다
 * @param purchasable 상품 전체 판매 허용(saleEnabled)과 공개 판매 상태(ON_SALE/SOLD_OUT)에 따른 진입 가능 표시. 최종 수량은
 *     Core가 판단한다
 * @param maxQuantity purchasable=true이면 입력 형식 상한 999999999, 아니면 0. 실제 재고 상한이 아니다
 * @param brandName 브랜드명(판매자명). 모르면 null
 * @param originalPrice 할인 전 원래 가격 (원). 모르면 null 이고 화면은 세일 문구를 숨긴다
 * @param freeShipping 무료배송 여부. 모르면 null 이고 화면은 무료배송 문구를 숨긴다
 * @param deliveryType 배송 유형 (DAWN, TODAY). 모르면 null 이고 화면은 배송 유형 문구를 숨긴다
 * @param skus 고른 옵션으로 SKU ID를 찾는 목록. 이전 Core 상품은 빈 목록이다
 */
public record PublicProductDetailResponse(
        Long productId,
        Integer version,
        String name,
        String description,
        String mainImageUrl,
        long price,
        SalesDisplayStatus salesStatus,
        int available,
        boolean purchasable,
        int maxQuantity,
        ProductCategory category,
        String brandName,
        Long originalPrice,
        Boolean freeShipping,
        DeliveryType deliveryType,
        List<Sku> skus) {

    /**
     * 옵션이 없는 상품도 options 가 빈 SKU 하나가 있다. price 는 표시용이며 주문 금액은 Core 가 계산한다. available 이 0이면 화면이 품절로
     * 보고 재입고 알림 신청을 받는다.
     */
    public record Sku(long skuId, List<SkuOption> options, long price, int available) {}

    public static PublicProductDetailResponse from(PublicProductDetail detail) {
        return new PublicProductDetailResponse(
                detail.productId(),
                detail.version(),
                detail.name(),
                detail.description(),
                detail.mainImageUrl(),
                detail.price(),
                detail.salesStatus(),
                detail.available(),
                detail.purchasable(),
                detail.maxQuantity(),
                detail.category(),
                detail.brandName(),
                detail.originalPrice(),
                detail.freeShipping(),
                detail.deliveryType(),
                detail.skus().stream()
                        .map(
                                sku ->
                                        new Sku(
                                                sku.skuId(),
                                                sku.options(),
                                                sku.price(),
                                                sku.available()))
                        .toList());
    }
}
