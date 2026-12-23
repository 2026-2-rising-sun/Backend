package com.shoppinglive.commercecore.coupon.dto;

/**
 * 쿠폰 받기 접수 응답이다. 발급을 약속하지 않으며, 발급되면 발급 알림과 내 쿠폰으로 알 수 있다. 이미 접수했거나 받은 회원이면 {@code
 * ALREADY_REQUESTED}다.
 */
public record CouponClaimAcceptedResponse(String couponId, Status status) {
    public enum Status {
        ACCEPTED,
        ALREADY_REQUESTED
    }

    public static CouponClaimAcceptedResponse accepted(String couponId) {
        return new CouponClaimAcceptedResponse(couponId, Status.ACCEPTED);
    }

    public static CouponClaimAcceptedResponse alreadyRequested(String couponId) {
        return new CouponClaimAcceptedResponse(couponId, Status.ALREADY_REQUESTED);
    }
}
