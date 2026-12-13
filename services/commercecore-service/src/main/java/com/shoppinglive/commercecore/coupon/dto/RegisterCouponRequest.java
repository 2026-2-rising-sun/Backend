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
        if (skuIds == null || skuIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new com.shoppinglive.commercecore.coupon.exception.InvalidCouponException(
                    "대상 SKU 번호를 확인해 주세요.");
        }
        skuIds = List.copyOf(skuIds);
    }
}
