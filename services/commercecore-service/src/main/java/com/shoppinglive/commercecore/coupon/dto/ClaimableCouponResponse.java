package com.shoppinglive.commercecore.coupon.dto;

import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import java.time.Instant;

public record ClaimableCouponResponse(
        String id,
        String name,
        long fixedDiscount,
        int remaining,
        Instant endsAt,
        Instant expiresAt) {
    public static ClaimableCouponResponse from(CouponDefinition definition) {
        return new ClaimableCouponResponse(
                definition.getCouponId(),
                definition.getName(),
                definition.getFixedDiscount(),
                definition.getIssuanceLimit() - definition.getIssuedCount(),
                definition.getEndsAt(),
                definition.getExpiresAt());
    }
}
