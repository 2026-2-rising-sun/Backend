package com.shoppinglive.commercecore.order.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OrderTest {
    private static final Instant NOW = Instant.parse("2026-12-13T00:00:00Z");

    @Test
    @DisplayName("품목 전량 환불로 쿠폰 연결을 해제해도 구매 당시 금액과 버전을 보존한다")
    void retainsPurchaseTermsAfterFullRefund() {
        Order order = Order.create(UUID.randomUUID(), "key", false, NOW);
        OrderItem item = OrderItem.create(1, 10, 7, "니트", null, 3, "coupon", NOW);
        item.applyPrice(1000, 100, NOW);
        order.updateAmounts(List.of(item), 1, NOW);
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
    @DisplayName("결제 금액은 판매자 수만큼 배송비 3,000원을 더한다")
    void addsShippingFeePerSeller() {
        Order order = Order.create(UUID.randomUUID(), "key", false, NOW);
        OrderItem item = OrderItem.create(1, 10, 7, "니트", null, 3, null, NOW);
        item.applyPrice(1000, 100, NOW);
        order.updateAmounts(List.of(item), 1, NOW);
        assertThat(order.getShippingFee()).isEqualTo(3000);
        assertThat(order.paymentAmount()).isEqualTo(3000 - 100 + 3000);
        order.updateAmounts(List.of(item), 2, NOW);
        assertThat(order.getShippingFee()).isEqualTo(6000);
        assertThat(order.paymentAmount()).isEqualTo(3000 - 100 + 6000);
    }

    @Test
    @DisplayName("승인을 요청한 주문은 결제 기한이 지나도 결과 확인 기한까지 기다린다")
    void waitsForApprovalResultAfterPaymentDeadline() {
        Order order = processingOrder(NOW.plusSeconds(599), NOW.plusSeconds(899));
        assertThat(order.expireIfDue(NOW.plusSeconds(600))).isFalse();
        assertThat(order.expireIfDue(NOW.plusSeconds(899))).isTrue();
        assertThat(order.getStatus()).isEqualTo(Order.Status.EXPIRED);
    }

    @Test
    @DisplayName("거절되면 결제 기한 안에서는 결제 대기로 돌아가고 기한이 지났으면 만료한다")
    void returnsToPendingOnlyBeforePaymentDeadline() {
        Order retryable = processingOrder(NOW.plusSeconds(60), NOW.plusSeconds(360));
        String orderNumber = retryable.getOrderNumber();
        retryable.declineApproval(NOW.plusSeconds(61));
        assertThat(retryable.getStatus()).isEqualTo(Order.Status.PENDING);
        assertThat(retryable.getOrderNumber()).isEqualTo(orderNumber);
        assertThat(retryable.getExpiresAt()).isEqualTo(NOW.plusSeconds(600));
        assertThat(retryable.getProcessingExpiresAt()).isNull();

        Order overdue = processingOrder(NOW.plusSeconds(599), NOW.plusSeconds(899));
        overdue.declineApproval(NOW.plusSeconds(600));
        assertThat(overdue.getStatus()).isEqualTo(Order.Status.EXPIRED);
    }

    @Test
    @DisplayName("승인을 요청한 주문은 주문서로 되돌릴 수 없다")
    void rejectsReturningProcessingOrderToDraft() {
        Order order = processingOrder(NOW, NOW.plusSeconds(300));
        assertThatThrownBy(() -> order.returnToDraft(NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    private Order processingOrder(Instant approvalStartedAt, Instant resultDeadline) {
        Order order = Order.create(UUID.randomUUID(), "key", true, NOW);
        order.startPayment(NOW, NOW.plusSeconds(600));
        order.startApproval(approvalStartedAt, resultDeadline);
        return order;
    }
}
