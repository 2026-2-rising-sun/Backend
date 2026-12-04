package com.shoppinglive.commercecore.payment.relay;

import jakarta.persistence.*;
import java.time.Instant;

/** 주문 결제 묶음에 연결된 원격 결제 ID와 승인 상태를 보관한다. */
@Entity
@Table(name = "order_payment_relay")
class OrderPaymentRelay {
    @Id
    @Column(name = "payment_group_id")
    private Long paymentGroupId;

    @Column(name = "remote_payment_id", unique = true)
    private Long remotePaymentId;

    @Column(name = "pg_order_id", length = 64)
    private String pgOrderId;

    @Column(name = "pg_provider", length = 32)
    private String pgProvider;

    @Column(name = "payment_status", nullable = false, length = 32)
    private String paymentStatus;

    @Column(name = "approved_at")
    private Instant approvedAt;

    private Instant approvalSendStartedAt;

    protected OrderPaymentRelay() {}

    OrderPaymentRelay(long groupId) {
        paymentGroupId = groupId;
        paymentStatus = "PREPARING";
    }
}
