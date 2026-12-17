package com.shoppinglive.commercecore.order.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderRefundStatusTest {
    private static final Instant NOW = Instant.parse("2026-12-13T00:00:00Z");

    @Test
    @DisplayName("한 품목만 전량 환불되면 부분 환불이고 모든 품목이 전량 환불되어야 환불 완료다")
    void requiresEveryItemToBeRefunded() {
        OrderItem shirt = paidItem(10);
        OrderItem hat = paidItem(20);
        List<OrderItem> orderItems = List.of(shirt, hat);
        assertThat(OrderRefundStatus.from(orderItems)).isEqualTo(OrderRefundStatus.NONE);

        shirt.recordRefund(1, NOW);
        assertThat(OrderRefundStatus.from(orderItems))
                .isEqualTo(OrderRefundStatus.PARTIALLY_REFUNDED);
        shirt.recordRefund(2, NOW);
        assertThat(OrderRefundStatus.from(orderItems))
                .isEqualTo(OrderRefundStatus.PARTIALLY_REFUNDED);

        hat.recordRefund(2, NOW);
        assertThat(OrderRefundStatus.from(orderItems)).isEqualTo(OrderRefundStatus.REFUNDED);
    }

    private OrderItem paidItem(long skuId) {
        OrderItem item = OrderItem.create(1, skuId, 7, "니트", null, 2, null, NOW);
        item.markPaid(NOW);
        return item;
    }
}
