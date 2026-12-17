package com.shoppinglive.catalog.product.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record ChangeSkuPriceRequest(@NotNull @Positive Long price) {}
