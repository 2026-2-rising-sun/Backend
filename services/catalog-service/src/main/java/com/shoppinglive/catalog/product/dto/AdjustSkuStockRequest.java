package com.shoppinglive.catalog.product.dto;

import jakarta.validation.constraints.NotNull;

/**
 * @param quantityDelta 더할 수량. 음수면 줄인다
 */
public record AdjustSkuStockRequest(@NotNull Integer quantityDelta) {}
