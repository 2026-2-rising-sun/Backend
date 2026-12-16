package com.shoppinglive.commercecore.order.exception;

/** 숨김·삭제·판매 준비 중이라 새로 주문할 수 없다는 Catalog의 확정 결과다. */
public class ProductNotOrderableException extends IllegalStateException {
    public ProductNotOrderableException(long productId) {
        super("현재 주문할 수 없는 상품입니다. 상품 ID=" + productId);
    }
}
