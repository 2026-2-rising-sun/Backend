package com.shoppinglive.commercecore.sku.dto;

import com.shoppinglive.commercecore.sku.entity.Sku;
import java.util.UUID;

/** 예약하지 않고 읽은 현재 값이라 주문할 때는 달라질 수 있다. */
public record SkuInfo(
        long skuId, long productId, UUID sellerId, long price, int available, boolean saleEnded) {
    public static SkuInfo from(Sku sku) {
        return new SkuInfo(
                sku.getSkuId(),
                sku.getProductId(),
                sku.getSellerId(),
                sku.getPrice(),
                sku.getAvailable(),
                sku.isSaleEnded());
    }
}
