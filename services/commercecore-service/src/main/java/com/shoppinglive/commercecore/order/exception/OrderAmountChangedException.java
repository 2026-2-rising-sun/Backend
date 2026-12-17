package com.shoppinglive.commercecore.order.exception;

import lombok.Getter;

@Getter
public final class OrderAmountChangedException extends RuntimeException {
    private final long currentAmount;

    public OrderAmountChangedException(long currentAmount) {
        super("주문서에서 확인한 결제 금액이 변경되었습니다.");
        this.currentAmount = currentAmount;
    }
}
