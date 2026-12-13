package com.shoppinglive.commercecore.refund.entity;

import jakarta.persistence.*;

import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "refund_request")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RefundRequest {
    @Id private long id;
    private String memberId;
    private String idempotencyKey;
    private String requestFingerprint;

    @Enumerated(EnumType.STRING)
    private RefundStatus status;

    private Instant createdAt;
    private Instant updatedAt;
}
