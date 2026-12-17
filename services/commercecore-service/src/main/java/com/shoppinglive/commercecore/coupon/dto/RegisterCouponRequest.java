package com.shoppinglive.commercecore.coupon.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public record RegisterCouponRequest(
        @NotBlank @Size(max = 100) String name,
        @Positive long fixedDiscount,
        @Positive @Max(10_000) int issuanceLimit,
        @NotNull Instant startsAt,
        @NotNull Instant endsAt,
        @NotNull Instant expiresAt,
        @NotEmpty @Size(max = 100) List<@NotNull @Positive Long> skuIds) {}
