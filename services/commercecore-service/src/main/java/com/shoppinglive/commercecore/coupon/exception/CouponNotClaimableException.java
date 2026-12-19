package com.shoppinglive.commercecore.coupon.exception;

/** 발급 기간이 아니거나 수량이 모두 소진된 쿠폰을 받으려 했다. 응답 메시지는 두 사유가 같다. */
public class CouponNotClaimableException extends InvalidCouponException {
    public enum Reason {
        OUTSIDE_PERIOD,
        SOLD_OUT
    }

    private final Reason reason;

    public CouponNotClaimableException(Reason reason) {
        super("발급 기간이 지났거나 발급 가능한 쿠폰이 없습니다.");
        this.reason = reason;
    }

    /** 비동기 발급 처리기가 미발급 사유(기간 종료·소진)를 구분해 셀 때 쓴다. */
    public Reason reason() {
        return reason;
    }
}
