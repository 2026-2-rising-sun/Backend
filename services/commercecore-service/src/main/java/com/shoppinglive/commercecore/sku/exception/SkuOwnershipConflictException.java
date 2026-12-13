package com.shoppinglive.commercecore.sku.exception;

public final class SkuOwnershipConflictException extends RuntimeException {
    public SkuOwnershipConflictException(final long skuId) {
        super("등록된 SKU의 상품 또는 판매자 소속과 일치하지 않습니다. skuId=" + skuId);
    }
}
