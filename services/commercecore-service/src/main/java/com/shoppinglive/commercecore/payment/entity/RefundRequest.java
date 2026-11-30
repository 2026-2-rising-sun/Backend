package com.shoppinglive.commercecore.payment.entity;

import com.shoppinglive.commercecore.payment.dto.RefundRequestRow;
import jakarta.persistence.*;
import java.time.Instant;
import org.hibernate.annotations.ColumnDefault;

/** 결제 묶음에서 고객이 요청한 환불 원장. */
@Entity
@Table(name = "refund_request")
@SqlResultSetMapping(
        name = RefundRequestRow.MAPPING,
        classes =
                @ConstructorResult(
                        targetClass = RefundRequestRow.class,
                        columns = {
                            @ColumnResult(name = "id"),
                            @ColumnResult(name = "payment_group_id"),
                            @ColumnResult(name = "refund_amount"),
                            @ColumnResult(name = "status", type = RefundStatus.class),
                            @ColumnResult(name = "requested_at", type = Instant.class),
                            @ColumnResult(name = "resolved_at", type = Instant.class),
                            @ColumnResult(name = "retry_count", type = Integer.class),
                            @ColumnResult(name = "next_action_at", type = Instant.class),
                            @ColumnResult(name = "refund_request_id")
                        }))
public class RefundRequest {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "payment_group_id", nullable = false)
    private long groupId;

    private String memberId;
    private String idempotencyKey;
    private String requestFingerprint;
    private long refundAmount;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private RefundStatus status;

    private Instant requestedAt;
    private Instant resolvedAt;
    private String resultDetail;
    private Instant createdAt;
    private Instant updatedAt;

    @ColumnDefault("0")
    private short retryCount;

    @Column(insertable = false)
    @ColumnDefault("CURRENT_TIMESTAMP")
    private Instant nextActionAt;

    protected RefundRequest() {}

    public RefundRequest(
            long groupId, String member, String key, String fingerprint, long amount, Instant now) {
        this.groupId = groupId;
        memberId = member;
        idempotencyKey = key;
        requestFingerprint = fingerprint;
        refundAmount = amount;
        status = RefundStatus.PROCESSING;
        requestedAt = now;
        createdAt = now;
        updatedAt = now;
    }

    public long getId() {
        return id;
    }
}
