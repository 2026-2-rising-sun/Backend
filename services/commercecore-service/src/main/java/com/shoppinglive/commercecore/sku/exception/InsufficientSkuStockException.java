package com.shoppinglive.commercecore.sku.exception;

public final class InsufficientSkuStockException extends RuntimeException {
    public InsufficientSkuStockException(final long skuId) {
        super("SKU 가용 재고가 부족합니다. skuId=" + skuId);
    }
}
