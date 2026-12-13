package com.shoppinglive.commercecore.cart.exception;

public final class CartItemNotFoundException extends RuntimeException {
    public CartItemNotFoundException() {
        super("장바구니 항목을 찾을 수 없습니다.");
    }
}
