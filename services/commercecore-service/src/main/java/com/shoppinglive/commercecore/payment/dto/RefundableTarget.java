package com.shoppinglive.commercecore.payment.dto;

import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderStatus;

public record RefundableTarget(
        long orderId,
        Long cartItemId,
        String productName,
        int quantity,
        long refundAmount,
        boolean refundable,
        String unavailableReason,
        long unitPrice,
        int succeededQuantity,
        int heldQuantity,
        int refundableQuantity,
        long remainingRefundableAmount) {
    public RefundableTarget(
            long orderId,
            Long cartItemId,
            String productName,
            int quantity,
            long refundAmount,
            boolean refundable,
            String unavailableReason) {
        this(
                orderId,
                cartItemId,
                productName,
                quantity,
                refundAmount,
                refundable,
                unavailableReason,
                0,
                0,
                0,
                refundableQuantity(refundable, quantity),
                refundAmount);
    }

    private static int refundableQuantity(boolean refundable, int quantity) {
        if (refundable) return quantity;
        return 0;
    }

    public record OrderSheetBalance(
            Long orderId,
            Long cartItemId,
            String productName,
            Integer quantity,
            Long unitPrice,
            Long payableAmount,
            Long succeededQuantity,
            Long heldQuantity,
            Long refundedOrHeldAmount) {}

    public static RefundableTarget forOrderSheet(OrderSheetBalance balance, String restriction) {
        int available =
                Math.toIntExact(
                        balance.quantity() - balance.succeededQuantity() - balance.heldQuantity());
        String reason;
        if (restriction == null && available <= 0) {
            reason = "ALREADY_REQUESTED";
        } else {
            reason = restriction;
        }
        long remainingAmount = balance.payableAmount() - balance.refundedOrHeldAmount();
        return new RefundableTarget(
                balance.orderId(),
                balance.cartItemId(),
                balance.productName(),
                balance.quantity(),
                remainingAmount,
                reason == null,
                reason,
                balance.unitPrice(),
                Math.toIntExact(balance.succeededQuantity()),
                Math.toIntExact(balance.heldQuantity()),
                available,
                remainingAmount);
    }

    public static RefundableTarget forLegacyOrder(Order order, boolean refundRequested) {
        boolean refunded = order.getStatus() == OrderStatus.REFUNDED;
        int quantity = order.getQuantity();
        int succeededQuantity = 0;
        int heldQuantity = 0;
        int remainingQuantity = 0;
        long remainingAmount = 0;
        if (refunded) {
            succeededQuantity = quantity;
        } else if (refundRequested) {
            heldQuantity = quantity;
        } else {
            remainingQuantity = quantity;
            remainingAmount = order.getPayableAmount();
        }
        return new RefundableTarget(
                order.getId(),
                order.getSourceCartItemId(),
                order.getProductNameSnapshot(),
                quantity,
                order.getPayableAmount(),
                false,
                "LEGACY_REFUND_UNAVAILABLE",
                order.getUnitPrice(),
                succeededQuantity,
                heldQuantity,
                remainingQuantity,
                remainingAmount);
    }
}
