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
            OrderItem.Status status) {}

    public static OrderView from(Order order, List<OrderItem> items) {
        var lines =
                items.stream()
                        .map(
                                i ->
                                        new Item(
                                                i.getId(),
                                                i.getSkuId(),
                                                i.getProductVersion(),
                                                i.getQuantity(),
                                                i.getUnitPrice(),
                                                i.getDiscountAmount(),
                                                i.getStatus()))
                        .toList();
        boolean full =
                !items.isEmpty()
                        && items.stream().allMatch(i -> i.getStatus() == OrderItem.Status.REFUNDED);
        boolean partial =
                items.stream()
                        .anyMatch(
                                i ->
                                        i.getStatus() == OrderItem.Status.PARTIALLY_REFUNDED
                                                || i.getStatus() == OrderItem.Status.REFUNDED);
        String refundStatus = full ? "REFUNDED" : partial ? "PARTIALLY_REFUNDED" : "NONE";
        return new OrderView(
                order.getId(),
                order.getOrderNumber(),
                order.getStatus(),
                refundStatus,
                order.getTotalAmount(),
                order.getDiscountAmount(),
                order.getExpiresAt(),
                order.getProcessingExpiresAt(),
                lines);
    }
}
