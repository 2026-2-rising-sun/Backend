package com.shoppinglive.notification.subscription.dto;

import java.time.Instant;

/**
 * 알림 신청 한 건.
 *
 * @param productId 재입고 신청한 SKU의 상품. 방송 신청이면 null이다
 */
public record AlertSubscription(long targetId, Long productId, Instant createdAt) {}
