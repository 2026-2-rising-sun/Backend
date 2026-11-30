package com.shoppinglive.commercecore.payment.entity;

import jakarta.persistence.*;

/** 환불 요청 원문과 마지막으로 적용한 결과를 보관한다. */
@Entity
@Table(name = "core_refund_intent")
@lombok.Getter
public class CoreRefundIntent {
    @Id
    @Column(name = "refund_request_id", length = 64)
    private String id;

    @Column(name = "payment_group_id", nullable = false)
    private Long groupId;

    @Column(name = "user_request_id")
    private Long userRefundRequestId;

    @Column(name = "purpose", nullable = false, length = 32)
    private String purpose;

    @Column(columnDefinition = "text")
    private String requestPayload;

    private String status;
    private String outcome;
    private String executionId;
    private long resultVersion;

    @Column(columnDefinition = "text")
    private String resultPayload;

    private java.time.Instant completedAt;

    @Column(columnDefinition = "text")
    private String failureCode;

    public CoreRefundIntent(
            String id, long groupId, Long userRefundRequestId, String purpose, String payload) {
        this.id = id;
        this.groupId = groupId;
        this.userRefundRequestId = userRefundRequestId;
        this.purpose = purpose;
        requestPayload = payload;
        status = "REQUESTED";
    }

    protected CoreRefundIntent() {}

    public void recordVersion(long version, String payload) {
        resultVersion = version;
        resultPayload = payload;
    }

    public void recordOutcome(
            String outcome,
            String execution,
            long version,
            String payload,
            java.time.Instant completed,
            String failure) {
        status =
                switch (outcome) {
                    case "UNKNOWN" -> "UNKNOWN";
                    case "FAILED" -> "FAILED";
                    default -> "COMPLETED";
                };
        this.outcome = outcome;
        executionId = execution;
        completedAt = completed;
        failureCode = failure;
        recordVersion(version, payload);
    }
}
