package com.shoppinglive.commercecore.order.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "payment_delivery_request")
public class PaymentDeliveryRequest {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @lombok.Getter
    private Long id;

    @Column(name = "request_id", nullable = false, unique = true, length = 36)
    @lombok.Getter
    private String requestId;

    @Column(nullable = false, length = 16)
    @lombok.Getter
    private String kind;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "payment_group_id")
    private Long paymentGroupId;

    @Column(name = "reference_number", nullable = false, length = 64)
    private String referenceNumber;

    @Column(nullable = false)
    private long amount;

    @Column(name = "request_key", nullable = false, length = 64)
    private String requestKey;

    @Column(name = "payment_id")
    private Long paymentId;

    @Column(name = "core_refund_request_id", unique = true)
    private Long coreRefundRequestId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String command;

    @Column(columnDefinition = "TEXT")
    @lombok.Getter
    private String result;

    @Column(nullable = false, length = 32)
    @lombok.Getter
    private String status;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @Column(name = "next_action_at", nullable = false)
    private Instant nextActionAt;

    protected PaymentDeliveryRequest() {}

    public PaymentDeliveryRequest(
            String requestId,
            String kind,
            Long orderId,
            Long groupId,
            String number,
            long amount,
            String key,
            Long paymentId,
            String command,
            Instant now) {
        this.requestId = requestId;
        this.kind = kind;
        this.orderId = orderId;
        paymentGroupId = groupId;
        referenceNumber = number;
        this.amount = amount;
        requestKey = key;
        this.paymentId = paymentId;
        this.command = command;
        status = "PROCESSING";
        requestedAt = nextActionAt = now;
    }

    public String getRequestKey() {
        return requestKey;
    }

    public String getCommand() {
        return command;
    }
}
