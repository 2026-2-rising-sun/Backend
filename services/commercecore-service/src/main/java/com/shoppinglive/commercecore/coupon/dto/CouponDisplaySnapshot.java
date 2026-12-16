package com.shoppinglive.commercecore.coupon.dto;

import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import java.time.Instant;
import java.util.List;

/** Catalog가 상품 화면에 표시할 쿠폰 정보. Catalog는 snapshotVersion이 더 큰 값만 반영한다. */
public record CouponDisplaySnapshot(
        String couponId,
        long snapshotVersion,
        String name,
        long fixedDiscount,
        List<Long> productIds,
        Instant startsAt,
        Instant endsAt,
        Instant expiresAt,
        boolean soldOut) {
    public static CouponDisplaySnapshot of(CouponDefinition definition, List<Long> productIds) {
        boolean soldOut = definition.isSoldOut();
        return new CouponDisplaySnapshot(
                definition.getCouponId(),
                // 쿠폰은 수정할 수 없어 표시 정보가 소진될 때 한 번만 바뀐다.
                soldOut ? 2 : 1,
                definition.getName(),
                definition.getFixedDiscount(),
                productIds,
                definition.getStartsAt(),
                definition.getEndsAt(),
                definition.getExpiresAt(),
                soldOut);
    }
}
