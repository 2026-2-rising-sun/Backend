package com.shoppinglive.commercecore.refund.dto;

/** refundable은 지금 새로 신청할 수 있는 수량이다. 처리 중인 환불의 수량은 빠지며, 환불 기간이 지나면 0이다. */
public record RefundQuantities(int refunded, int refundable) {}
