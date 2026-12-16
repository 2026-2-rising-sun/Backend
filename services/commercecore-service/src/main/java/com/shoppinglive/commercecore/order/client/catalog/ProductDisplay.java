package com.shoppinglive.commercecore.order.client.catalog;

import java.util.List;

/** 이름과 사진은 요청한 버전의 값이고, 옵션은 Catalog의 현재 표기다. */
public record ProductDisplay(long skuId, String name, String imageUrl, List<Option> options) {
    public record Option(String type, String value) {}
}
