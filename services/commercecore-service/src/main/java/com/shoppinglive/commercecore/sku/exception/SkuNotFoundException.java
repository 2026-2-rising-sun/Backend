package com.shoppinglive.commercecore.sku.exception;

public final class SkuNotFoundException extends RuntimeException {
    public SkuNotFoundException(final long skuId) {
        super("등록된 SKU를 찾을 수 없습니다. skuId=" + skuId);
    }
}
