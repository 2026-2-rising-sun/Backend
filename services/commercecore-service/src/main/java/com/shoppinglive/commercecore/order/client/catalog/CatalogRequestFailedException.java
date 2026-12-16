package com.shoppinglive.commercecore.order.client.catalog;

/** Catalog의 응답을 받지 못했거나 해석할 수 없다. 상품 버전이 없다는 뜻이 아니다. */
public final class CatalogRequestFailedException extends RuntimeException {
    public CatalogRequestFailedException(String reason) {
        super("상품 정보를 조회하지 못했습니다. 사유=" + reason);
    }

    public CatalogRequestFailedException(Throwable cause) {
        super("상품 정보를 조회하지 못했습니다.", cause);
    }
}
