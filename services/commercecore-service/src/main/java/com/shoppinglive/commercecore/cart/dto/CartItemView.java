package com.shoppinglive.commercecore.cart.dto;

import com.shoppinglive.commercecore.cart.entity.CartItem;

public record CartItemView(long itemId, long skuId, int quantity) {
    public static CartItemView from(CartItem item) {
        return new CartItemView(item.getId(), item.getSkuId(), item.getQuantity());
    }
}
