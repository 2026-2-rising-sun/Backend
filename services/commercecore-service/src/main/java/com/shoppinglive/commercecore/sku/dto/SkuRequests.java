package com.shoppinglive.commercecore.sku.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public final class SkuRequests {
    private SkuRequests() {}

    public record Registration(
            @NotNull @Positive Long productId,
            @NotNull UUID sellerId,
            @NotNull @Positive Long price,
            @NotNull @PositiveOrZero Integer available) {}

    public record PriceChange(@NotNull UUID sellerId, @NotNull @Positive Long price) {}

    public record StockAdjustment(@NotNull UUID sellerId, @NotNull Integer quantityDelta) {}

    public record SaleEnd(@NotNull UUID sellerId) {}
}
