package com.shoppinglive.commercecore.order.dto;

import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.order.entity.OrderRefundStatus;
import java.time.Instant;
import java.util.List;

public record OrderView(
        long id,
        String orderNumber,
        Order.Status status,
        OrderRefundStatus refundStatus,
        long totalAmount,
        long discountAmount,
        long shippingFee,
        long paymentAmount,
        Instant expiresAt,
        Instant processingExpiresAt,
        Instant paidAt,
        Instant createdAt,
        List<Item> items) {
    public record Item(
            long id,
            long skuId,
            int productVersion,
            int quantity,
            long unitPrice,
            long discountAmount,
            String memberCouponId,
            OrderItem.Status status) {
        private static Item from(OrderItem item) {
            return new Item(
                    item.getId(),
                    item.getSkuId(),
                    item.getProductVersion(),
                    item.getQuantity(),
                    item.getUnitPrice(),
                    item.getDiscountAmount(),
                    item.getMemberCouponId(),
                    item.getStatus());
        }
    }

    public static OrderView from(Order order, List<OrderItem> orderItems) {
        return new OrderView(
                order.getId(),
                order.getOrderNumber(),
                order.getStatus(),
                OrderRefundStatus.from(orderItems),
                order.getTotalAmount(),
                order.getDiscountAmount(),
                order.getShippingFee(),
                order.paymentAmount(),
                order.getExpiresAt(),
                order.getProcessingExpiresAt(),
                order.getPaidAt(),
                order.getCreatedAt(),
                orderItems.stream().map(Item::from).toList());
    }
}
