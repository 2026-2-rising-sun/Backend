package com.shoppinglive.commercecore.cart.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record AddCartItemRequest(
        @NotNull @Positive Long skuId, @NotNull @Positive Integer quantity) {}
