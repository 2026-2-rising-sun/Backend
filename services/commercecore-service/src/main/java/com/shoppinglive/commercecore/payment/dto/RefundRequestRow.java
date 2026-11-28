package com.shoppinglive.commercecore.payment.dto;

import com.shoppinglive.commercecore.payment.entity.RefundStatus;
import java.time.Instant;

public record RefundRequestRow(
        Long id,
        Long groupId,
        Long amount,
        RefundStatus status,
        Instant requestedAt,
        Instant resolvedAt,
        Integer retryCount,
        Instant nextActionAt,
        String kafkaRequestId) {
    public static final String MAPPING = "RefundRequestRow";
}
