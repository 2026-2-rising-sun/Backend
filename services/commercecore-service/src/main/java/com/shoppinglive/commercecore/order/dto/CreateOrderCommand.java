package com.shoppinglive.commercecore.order.dto;

import java.util.List;

public record CreateOrderCommand(
        String memberId,
        String requestKey,
        boolean cartOrder,
        List<Item> items,
        long expectedAmount) {
    public record Item(
            Long cartItemId, long skuId, int productVersion, int quantity, String memberCouponId) {}
}
