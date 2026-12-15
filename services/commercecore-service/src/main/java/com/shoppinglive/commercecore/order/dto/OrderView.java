package com.shoppinglive.commercecore.order.dto;

import com.shoppinglive.commercecore.order.entity.*;
import java.time.Instant;
import java.util.List;

public record OrderView(
        long id,
        String orderNumber,
        Order.Status status,
        String refundStatus,
        long totalAmount,
        long discountAmount,
        Instant expiresAt,
        Instant processingExpiresAt,
        List<Item> items) {
    public record Item(
            long id,
            long skuId,
            int productVersion,
            int quantity,
            long unitPrice,
            long discountAmount,
            OrderItem.Status status) {
        private static Item from(OrderItem item) {
            return new Item(
                    item.getId(),
                    item.getSkuId(),
                    item.getProductVersion(),
                    item.getQuantity(),
                    item.getUnitPrice(),
                    item.getDiscountAmount(),
                    item.getStatus());
        }
    }

    public static OrderView from(Order order, List<OrderItem> orderItems) {
        return new OrderView(
                order.getId(),
                order.getOrderNumber(),
                order.getStatus(),
                refundStatus(orderItems),
                order.getTotalAmount(),
                order.getDiscountAmount(),
                order.getExpiresAt(),
                order.getProcessingExpiresAt(),
                orderItems.stream().map(Item::from).toList());
    }

    private static String refundStatus(List<OrderItem> orderItems) {
        long refundedItems = countByStatus(orderItems, OrderItem.Status.REFUNDED);
        if (refundedItems > 0 && refundedItems == orderItems.size()) {
            return "REFUNDED";
        }
        if (refundedItems > 0
                || countByStatus(orderItems, OrderItem.Status.PARTIALLY_REFUNDED) > 0) {
            return "PARTIALLY_REFUNDED";
        }
        return "NONE";
    }

    private static long countByStatus(List<OrderItem> orderItems, OrderItem.Status status) {
        return orderItems.stream().filter(item -> item.getStatus() == status).count();
    }
}
