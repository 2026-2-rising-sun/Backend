package com.shoppinglive.commercecore.client.catalog;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** 이름과 사진은 version의 값이고, 옵션과 orderable은 Catalog의 현재 값이다. orderable에는 재고가 반영되지 않는다. */
public record ProductDisplay(
        long skuId,
        // version과 orderable이 빠지면 0이나 false로 읽지 않고 잘못된 응답으로 처리한다.
        @JsonProperty(required = true) int version,
        String name,
        String imageUrl,
        @JsonProperty(required = true) boolean orderable,
        List<Option> options) {
    public record Option(String type, String value) {}
}
