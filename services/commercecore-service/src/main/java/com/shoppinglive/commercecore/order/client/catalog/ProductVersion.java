package com.shoppinglive.commercecore.order.client.catalog;

/** 주문 품목이 가리키는 상품 정보. 이름과 사진은 버전으로, 옵션은 SKU로 찾는다. */
public record ProductVersion(long skuId, long productId, int version) {}
