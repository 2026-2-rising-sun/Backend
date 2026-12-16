package com.shoppinglive.commercecore.order.dto;

import com.shoppinglive.commercecore.order.entity.Order;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Payment에 결제를 만들 때 필요한 주문 정보다. */
public record OrderPayment(
        UUID memberId,
        String orderNumber,
        Order.Status status,
        long amount,
        Instant expiresAt,
        List<SellerAmount> sellerAmounts) {}
