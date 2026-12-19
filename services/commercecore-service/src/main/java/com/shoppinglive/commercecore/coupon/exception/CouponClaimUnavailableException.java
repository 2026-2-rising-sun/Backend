package com.shoppinglive.commercecore.coupon.exception;

/** 쿠폰 신청을 큐에 넣지 못해 접수하지 않았다. */
public class CouponClaimUnavailableException extends RuntimeException {
    public CouponClaimUnavailableException(String couponId, Throwable cause) {
        super("쿠폰 신청을 큐에 넣지 못했습니다. couponId=" + couponId, cause);
    }
}
