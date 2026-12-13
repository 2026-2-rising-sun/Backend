package com.shoppinglive.commercecore.order.exception;

/** 요청한 상품에 해당 표시 버전이 없다는 Catalog의 확정 결과다. */
public class ProductVersionNotFoundException extends IllegalArgumentException {
    public ProductVersionNotFoundException(long productId, int productVersion) {
        super("해당 상품 버전이 존재하지 않습니다. 상품 ID=" + productId + ", 버전=" + productVersion);
    }
}
