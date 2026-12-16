package com.shoppinglive.commercecore.coupon.dto;

import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.entity.MemberCoupon;
import java.time.Instant;
import java.util.List;

/** id는 주문할 때 보내는 memberCouponId이고, skuIds는 이 쿠폰을 적용할 수 있는 SKU다. */
public record MemberCouponResponse(
        String id,
        String couponId,
        String name,
        long fixedDiscount,
        Status status,
        Instant claimedAt,
        Instant expiresAt,
        List<Long> skuIds) {
    public enum Status {
        AVAILABLE,
        RESERVED,
        USED,
        EXPIRED
    }

    public static MemberCouponResponse of(
            MemberCoupon coupon, CouponDefinition definition, List<Long> skuIds, Instant now) {
        return new MemberCouponResponse(
                coupon.getId(),
                coupon.getCouponId(),
                definition.getName(),
                definition.getFixedDiscount(),
                status(coupon, definition, now),
                coupon.getCreatedAt(),
                definition.getExpiresAt(),
                skuIds);
    }

    private static Status status(MemberCoupon coupon, CouponDefinition definition, Instant now) {
        return switch (coupon.getStatus()) {
            case AVAILABLE ->
                    now.isBefore(definition.getExpiresAt()) ? Status.AVAILABLE : Status.EXPIRED;
            case RESERVED -> Status.RESERVED;
            case USED -> Status.USED;
        };
    }
}
