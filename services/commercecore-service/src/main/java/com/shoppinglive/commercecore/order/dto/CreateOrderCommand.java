package com.shoppinglive.commercecore.order.dto;

import java.util.List;
import java.util.UUID;
import org.springframework.util.Assert;

public record CreateOrderCommand(
        UUID memberId,
        String requestKey,
        boolean cartOrder,
        List<Item> items,
        long expectedAmount) {
    public CreateOrderCommand {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");
    }

    public record Item(
            Long cartItemId, long skuId, int productVersion, int quantity, String memberCouponId) {}
}
