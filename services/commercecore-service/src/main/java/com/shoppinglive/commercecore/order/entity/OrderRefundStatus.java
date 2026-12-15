package com.shoppinglive.commercecore.order.entity;

import java.util.List;

/** 품목별 환불 성공 상태로 계산하는 주문 전체의 환불 진행 상태다. */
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
