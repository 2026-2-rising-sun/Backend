package com.shoppinglive.commercecore.order.exception;

public final class CartQuantityChangedException extends RuntimeException {
    public CartQuantityChangedException() {
        super("장바구니 수량이 변경되었습니다.");
    }
}
