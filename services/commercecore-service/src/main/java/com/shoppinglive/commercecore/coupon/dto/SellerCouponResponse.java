package com.shoppinglive.commercecore.coupon.dto;

import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import java.time.Instant;
import java.util.List;

public record SellerCouponResponse(
        String id,
        String name,
        long fixedDiscount,
        int issuanceLimit,
        int issuedCount,
        Instant startsAt,
        Instant endsAt,
        Instant expiresAt,
        List<Long> skuIds) {
    public static SellerCouponResponse of(CouponDefinition definition, List<Long> skuIds) {
        return new SellerCouponResponse(
                definition.getCouponId(),
                definition.getName(),
                definition.getFixedDiscount(),
                definition.getIssuanceLimit(),
                definition.getIssuedCount(),
                definition.getStartsAt(),
                definition.getEndsAt(),
                definition.getExpiresAt(),
                skuIds);
    }
}
