package com.shoppinglive.commercecore.product.dto;

/**
 * 삭제되지 않은 상품의 조회용 요약. 판매가 중지된 상품도 포함한다.
 *
 * @param mainImageUrl 조회 시점에 생성한 표시용 URL
 */
public record ProductSnapshot(
        Long id, String name, String mainImageUrl, String sellerId, boolean saleEnabled) {
    public ProductSnapshot(Long id, String name, String mainImageUrl, String sellerId) {
        this(id, name, mainImageUrl, sellerId, true);
    }

    public ProductSnapshot(Long id, String name, String mainImageUrl) {
        this(id, name, mainImageUrl, null, true);
    }
}
