package com.shoppinglive.commercecore.order.client.catalog;

/** 상품과 버전의 존재를 확인한다. 조회 자체가 실패하면 예외를 전달한다. */
public interface CatalogProductVersionClient {
    boolean exists(long productId, int productVersion);
}
