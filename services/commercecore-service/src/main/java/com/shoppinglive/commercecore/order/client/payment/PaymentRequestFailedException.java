package com.shoppinglive.commercecore.order.client.payment;

/** 결제창을 열지 못했다. 주문의 예약은 유지되므로 결제 기한 안에 다시 시도할 수 있다. */
public final class PaymentRequestFailedException extends RuntimeException {
    public PaymentRequestFailedException(String reason) {
        super("결제창을 열지 못했습니다. 사유=" + reason);
    }

    public PaymentRequestFailedException(Throwable cause) {
        super("결제창을 열지 못했습니다.", cause);
    }
}
