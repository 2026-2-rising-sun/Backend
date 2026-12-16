package com.shoppinglive.commercecore.order.dto;

import com.shoppinglive.commercecore.order.entity.Order;
import java.time.Instant;

/** started가 true일 때만 Payment에 승인을 요청한다. false면 이미 요청했거나 끝난 주문이다. */
public record ApprovalStart(
        long orderId, Order.Status status, long amount, Instant resultDeadline, boolean started) {}
