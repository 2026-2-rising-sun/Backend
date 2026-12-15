package com.shoppinglive.commercecore.order.exception;

public final class OrderNotFoundException extends RuntimeException {
    public OrderNotFoundException(long orderId) {
        super("주문을 찾을 수 없습니다. 주문 ID=" + orderId);
    }

    public OrderNotFoundException(String orderNumber) {
        super("주문을 찾을 수 없습니다. 주문번호=" + orderNumber);
    }
}
