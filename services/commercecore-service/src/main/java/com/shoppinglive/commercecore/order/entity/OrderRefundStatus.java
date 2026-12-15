package com.shoppinglive.commercecore.order.entity;

import java.util.List;

/** 품목 상태와 어긋나지 않도록 주문에 저장하지 않고 조회할 때 계산한다. */
public enum OrderRefundStatus {
    NONE,
    PARTIALLY_REFUNDED,
    REFUNDED;

    public static OrderRefundStatus from(List<OrderItem> orderItems) {
        long refundedItems = countByStatus(orderItems, OrderItem.Status.REFUNDED);
        if (refundedItems > 0 && refundedItems == orderItems.size()) {
            return REFUNDED;
        }
        if (refundedItems > 0
                || countByStatus(orderItems, OrderItem.Status.PARTIALLY_REFUNDED) > 0) {
            return PARTIALLY_REFUNDED;
        }
        return NONE;
    }

    private static long countByStatus(List<OrderItem> orderItems, OrderItem.Status status) {
        return orderItems.stream().filter(item -> item.getStatus() == status).count();
    }
}
