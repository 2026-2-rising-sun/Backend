package com.shoppinglive.commercecore.order.exception;

/** 요청한 품목으로 주문을 만들 수 없다. 같은 내용으로 다시 요청해도 실패한다. */
public class InvalidOrderException extends IllegalArgumentException {
    public InvalidOrderException(String message) {
        super(message);
    }
}
