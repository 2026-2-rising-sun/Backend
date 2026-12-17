package com.shoppinglive.commercecore.sku.exception;

public final class SkuSaleEndedException extends RuntimeException {
    public SkuSaleEndedException(final long skuId) {
        super("판매가 종료된 SKU는 예약할 수 없습니다. skuId=" + skuId);
    }
}
