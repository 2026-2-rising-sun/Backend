package com.shoppinglive.commercecore.coupon.exception;

/** 같은 쿠폰의 발급 락을 대기 한도 안에 얻지 못했다. 발급하지 않았으므로 다시 시도해도 된다. */
public class CouponClaimBusyException extends RuntimeException {
    public CouponClaimBusyException() {
        super("쿠폰 받기 요청이 많습니다. 잠시 후 다시 시도해 주세요.");
    }
}
