package com.shoppinglive.commercecore.refund.dto;

import com.shoppinglive.commercecore.refund.entity.RefundStatus;

public record RefundReceipt(
        long requestId, RefundStatus status, long amount, long shippingAmount) {}
