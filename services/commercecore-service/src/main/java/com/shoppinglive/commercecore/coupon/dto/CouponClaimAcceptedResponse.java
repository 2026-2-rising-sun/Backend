package com.shoppinglive.commercecore.coupon.dto;

/** 쿠폰 받기를 접수했다는 응답이다. 발급을 약속하지 않으며, 발급되면 발급 알림과 내 쿠폰으로 알 수 있다. */
public record CouponClaimAcceptedResponse(String couponId, Status status) {
    public enum Status {
        ACCEPTED
    }

    public static CouponClaimAcceptedResponse accepted(String couponId) {
        return new CouponClaimAcceptedResponse(couponId, Status.ACCEPTED);
    }
}
