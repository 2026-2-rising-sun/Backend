package com.shoppinglive.commercecore.cart.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** quantity는 더하거나 뺄 값이 아니라 바꾼 뒤의 수량이다. */
public record ChangeCartQuantityRequest(@NotNull @Positive Integer quantity) {}
