package com.shoppinglive.commercecore.coupon.exception;

public class CouponNotFoundException extends RuntimeException {
    public CouponNotFoundException(String couponId) {
        super("쿠폰을 찾을 수 없습니다. couponId=" + couponId);
    }
}
