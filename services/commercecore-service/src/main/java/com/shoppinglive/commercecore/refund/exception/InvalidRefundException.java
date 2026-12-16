package com.shoppinglive.commercecore.refund.exception;

/** 환불 요청의 형식이 잘못됐다. 같은 내용으로 다시 요청해도 실패한다. */
public class InvalidRefundException extends IllegalArgumentException {
    public InvalidRefundException(String message) {
        super(message);
    }
}
