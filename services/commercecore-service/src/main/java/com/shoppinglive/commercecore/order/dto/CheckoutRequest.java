package com.shoppinglive.commercecore.order.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** amount는 고객이 화면에서 확인한 결제 금액이다. */
public record CheckoutRequest(@NotNull @Positive Long amount) {}
