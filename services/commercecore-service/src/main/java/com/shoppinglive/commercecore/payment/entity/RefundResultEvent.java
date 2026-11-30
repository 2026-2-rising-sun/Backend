package com.shoppinglive.commercecore.payment.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "core_refund_result_event")
public class RefundResultEvent {
    @Id private String eventId;
    private String refundRequestId;

    @Column(columnDefinition = "text", nullable = false)
    private String payload;

    protected RefundResultEvent() {}

    public RefundResultEvent(String eventId, String refundRequestId, String payload) {
        this.eventId = eventId;
        this.refundRequestId = refundRequestId;
        this.payload = payload;
    }

    public String payload() {
        return payload;
    }
}
