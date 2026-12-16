package com.shoppinglive.commercecore.coupon.exception;

/** 발급 기간이 아니거나 수량이 모두 소진된 쿠폰을 받으려 했다. */
public class CouponNotClaimableException extends InvalidCouponException {
    public CouponNotClaimableException() {
        super("발급 기간이 지났거나 발급 가능한 쿠폰이 없습니다.");
    }
}
