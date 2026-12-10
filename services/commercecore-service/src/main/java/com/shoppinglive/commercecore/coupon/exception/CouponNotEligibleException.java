package com.shoppinglive.commercecore.coupon.exception;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;

/** 쿠폰 비교군 회원의 새 쿠폰 수령 거절 (ADR 0484). 403 COUPON_NOT_ELIGIBLE 로 응답한다. */
public class CouponNotEligibleException extends BusinessException {
    public static final String CODE = "COUPON_NOT_ELIGIBLE";

    public CouponNotEligibleException() {
        super(ErrorCode.FORBIDDEN, "지금은 쿠폰을 받을 수 없습니다.");
    }
}
