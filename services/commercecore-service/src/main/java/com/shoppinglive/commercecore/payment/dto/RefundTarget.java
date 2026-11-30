package com.shoppinglive.commercecore.payment.dto;

/**
 * @param orderId 환불 대상으로 선택한 주문 항목의 ID
 */
public record RefundTarget(
        Long cartItemId,
        long orderId,
        long productId,
        String productName,
        int quantity,
        long refundAmount) {}
