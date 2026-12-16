package com.shoppinglive.commercecore.order.exception;

/** 승인을 확인 중이거나 끝난 주문이라 품목을 바꿀 수 없다. */
public class OrderNotEditableException extends IllegalStateException {
    public OrderNotEditableException(String message) {
        super(message);
    }
}
