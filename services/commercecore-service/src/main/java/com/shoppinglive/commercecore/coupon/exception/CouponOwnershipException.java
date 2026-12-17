package com.shoppinglive.commercecore.coupon.exception;

public class CouponOwnershipException extends RuntimeException {
    public CouponOwnershipException(String couponId) {
        super("다른 판매자의 쿠폰입니다. couponId=" + couponId);
    }
}
