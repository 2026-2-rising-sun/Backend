package com.shoppinglive.commercecore.refund.dto;

import com.shoppinglive.commercecore.refund.entity.RefundItem;
import com.shoppinglive.commercecore.refund.entity.RefundRequest;
import com.shoppinglive.commercecore.refund.entity.RefundStatus;
import java.time.Instant;
import java.util.List;

/** completedAt은 환불 결과가 확정된 시각이며 처리 중이면 null이다. */
public record RefundView(
        long requestId,
        RefundStatus status,
        long amount,
        long shippingAmount,
        Instant requestedAt,
        Instant completedAt,
        List<Item> items) {
    public record Item(long orderItemId, int quantity, long amount) {}

    public static RefundView from(RefundRequest request, List<RefundItem> refundItems) {
        return new RefundView(
                request.getId(),
                request.getStatus(),
                refundItems.stream()
                        .mapToLong(item -> item.getRefundAmount() + item.getShippingAmount())
                        .sum(),
                refundItems.stream().mapToLong(RefundItem::getShippingAmount).sum(),
                request.getCreatedAt(),
                request.getStatus() == RefundStatus.PENDING ? null : request.getUpdatedAt(),
                refundItems.stream()
                        .map(
                                item ->
                                        new Item(
                                                item.getId().getOrderItemId(),
                                                item.getQuantity(),
                                                item.getRefundAmount()))
                        .toList());
    }
}
