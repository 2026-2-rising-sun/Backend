package com.shoppinglive.commercecore.order.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderTest {
    private static final Instant NOW = Instant.parse("2026-12-13T00:00:00Z");

    @Test
    @DisplayName("품목 전량 환불로 쿠폰 연결을 해제해도 구매 당시 금액과 버전을 보존한다")
    void retainsPurchaseTermsAfterFullRefund() {
        Order order = Order.create(UUID.randomUUID(), "key", false, NOW, NOW.plusSeconds(600));
        OrderItem item = OrderItem.create(1, 10, 7, 3, 1000, NOW);
        item.applyCoupon("coupon", 100);
        order.include(item);
        item.markPaid(NOW);
        item.recordRefund(2, NOW);
        assertThat(item.getMemberCouponId()).isEqualTo("coupon");
        item.recordRefund(3, NOW);
        assertThat(item.getMemberCouponId()).isNull();
        assertThat(item.getProductVersion()).isEqualTo(7);
        assertThat(item.getDiscountAmount()).isEqualTo(100);
        assertThat(order.getTotalAmount()).isEqualTo(3000);
        assertThat(order.getDiscountAmount()).isEqualTo(100);
    }

    @Test
    @DisplayName("승인 접수 후 생성 기한을 넘겨도 승인 기한까지 기다리고 경계에서 보상 대기로 전이한다")
    void waitsForProcessingDeadline() {
        Order order = Order.create(UUID.randomUUID(), "key", true, NOW, NOW.plusSeconds(600));
        order.startApproval(NOW.plusSeconds(599), NOW.plusSeconds(1199));
        assertThat(order.expireIfDue(NOW.plusSeconds(600))).isFalse();
        assertThat(order.expireIfDue(NOW.plusSeconds(1199))).isTrue();
        assertThat(order.getStatus()).isEqualTo(Order.Status.COMPENSATION_PENDING);
    }
}
