package com.shoppinglive.commercecore.order.exception;

public final class OrderAmountChangedException extends RuntimeException {
    public OrderAmountChangedException() {
        super("주문서에서 확인한 결제 금액이 변경되었습니다.");
    }
}
