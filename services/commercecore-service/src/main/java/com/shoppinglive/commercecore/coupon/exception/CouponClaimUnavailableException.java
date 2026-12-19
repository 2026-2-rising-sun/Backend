package com.shoppinglive.commercecore.coupon.exception;

/** 쿠폰 신청을 발급 대기열에 넣지 못했다. 접수되지 않았으므로 회원이 다시 신청해야 한다. */
public class CouponClaimUnavailableException extends RuntimeException {
    public CouponClaimUnavailableException(String couponId, Throwable cause) {
        super("쿠폰 신청을 발급 대기열에 넣지 못했습니다. couponId=" + couponId, cause);
    }
}
