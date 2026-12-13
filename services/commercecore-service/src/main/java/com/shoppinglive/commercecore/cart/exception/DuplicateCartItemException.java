package com.shoppinglive.commercecore.cart.exception;

public final class DuplicateCartItemException extends RuntimeException {
    public DuplicateCartItemException() {
        super("이미 장바구니에 담은 SKU입니다.");
    }
}
