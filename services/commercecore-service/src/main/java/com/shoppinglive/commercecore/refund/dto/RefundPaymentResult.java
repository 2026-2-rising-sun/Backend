package com.shoppinglive.commercecore.refund.dto;

import com.shoppinglive.commercecore.refund.entity.RefundStatus;

/** Payment가 확정한 환불 결과. refundedAmount는 실제로 환불한 금액이며 실패하면 0이다. */
public record RefundPaymentResult(
        long requestId, String orderRef, RefundStatus status, long refundedAmount) {}
