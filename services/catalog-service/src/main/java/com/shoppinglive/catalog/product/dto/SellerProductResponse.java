package com.shoppinglive.catalog.product.dto;

import com.shoppinglive.catalog.client.commercecore.SalesDisplayStatus;
import com.shoppinglive.catalog.product.entity.ManagedProduct;
import com.shoppinglive.catalog.product.entity.ProductCategory;
import java.util.List;

/**
 * @param status READY면 Core에 SKU를 등록하는 중이라 아직 주문할 수 없다
 */
public record SellerProductResponse(
        long productId,
        int version,
        String name,
        String description,
        ProductCategory category,
        String mainImageUrl,
        SalesDisplayStatus status,
        List<Sku> skus) {

    public static SellerProductResponse of(
            ManagedProduct product, String mainImageUrl, List<Sku> skus) {
        return new SellerProductResponse(
                product.productId(),
                product.version(),
                product.name(),
                product.description(),
                product.category(),
                mainImageUrl,
                product.status().displayStatus(),
                skus);
    }

    /** price는 등록하거나 마지막으로 바꾼 가격이다. available은 Core가 마지막으로 알려 준 재고라 최근 주문이 늦게 반영될 수 있다. */
    public record Sku(long skuId, List<SkuOption> options, long price, int available) {}
}
