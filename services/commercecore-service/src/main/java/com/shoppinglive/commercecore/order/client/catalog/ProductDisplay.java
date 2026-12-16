package com.shoppinglive.commercecore.order.client.catalog;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** 이름과 사진은 version의 값이고, 옵션과 orderable은 Catalog의 현재 값이다. orderable에는 재고가 반영되지 않는다. */
public record ProductDisplay(
        long skuId,
        int version,
        String name,
        String imageUrl,
        // 값이 없으면 주문할 수 없는 상품이 아니라 잘못된 응답으로 처리한다.
        @JsonProperty(required = true) boolean orderable,
        List<Option> options) {
    public record Option(String type, String value) {}
}
