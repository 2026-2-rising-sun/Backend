package com.shoppinglive.commercecore.order.dto;

import java.time.Instant;
import java.util.List;

/** 주문에 반영한 고객 환불 한 건. quantity와 amount는 누적이 아니라 이번에 환불한 값이다. */
public record OrderRefund(
        long refundId, long amount, long shippingAmount, Instant completedAt, List<Item> items) {
    public record Item(long orderItemId, int quantity, long amount, boolean couponRestored) {}
}
