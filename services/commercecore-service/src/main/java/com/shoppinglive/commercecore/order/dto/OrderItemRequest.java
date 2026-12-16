package com.shoppinglive.commercecore.order.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.UUID;

public record OrderItemRequest(
        @NotNull @Positive Long skuId,
        @NotNull @Positive Integer productVersion,
        @NotNull @Positive Integer quantity,
        UUID memberCouponId) {
    public CreateOrderCommand.Item toCommandItem() {
        return new CreateOrderCommand.Item(
                skuId,
                productVersion,
                quantity,
                memberCouponId == null ? null : memberCouponId.toString());
    }
}
