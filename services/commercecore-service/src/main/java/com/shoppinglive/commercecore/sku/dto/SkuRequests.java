package com.shoppinglive.commercecore.sku.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

public final class SkuRequests {
    private SkuRequests() {}

    public record Registration(
            @NotNull @Positive Long productId,
            @NotBlank String sellerId,
            @NotNull @Positive Long price,
            @NotNull @PositiveOrZero Integer available) {}

    public record PriceChange(@NotBlank String sellerId, @NotNull @Positive Long price) {}

    public record StockAdjustment(@NotBlank String sellerId, @NotNull Integer quantityDelta) {}

    public record SaleEnd(@NotBlank String sellerId) {}
}
