package com.shoppinglive.commercecore.coupon.dto;

import java.time.Instant;
import java.util.List;

public record RegisterCouponRequest(
        String name,
        long fixedDiscount,
        int issuanceLimit,
        Instant startsAt,
        Instant endsAt,
        Instant expiresAt,
        List<Long> skuIds) {
    public RegisterCouponRequest {
        skuIds = List.copyOf(skuIds);
    }
}
