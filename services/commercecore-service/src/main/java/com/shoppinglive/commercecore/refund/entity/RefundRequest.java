package com.shoppinglive.commercecore.refund.entity;

import com.shoppinglive.commercecore.refund.exception.RefundConflictException;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "refund_request")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RefundRequest {
    @Id private long id;

    @JdbcTypeCode(SqlTypes.VARCHAR)
    private UUID memberId;

    private String idempotencyKey;
    private String requestFingerprint;

    @Enumerated(EnumType.STRING)
    private RefundStatus status;

    private Instant createdAt;
    private Instant updatedAt;

    /** 이미 반영한 결과와 확정 뒤 늦게 도착한 미확정 결과는 자원을 변경하지 않는다. */
    public boolean applyResult(RefundStatus next, Instant now) {
        if (next == null || next == RefundStatus.PENDING) {
            throw new IllegalArgumentException("환불 결과 상태가 올바르지 않습니다.");
        }
        if (status == next) {
            return false;
        }
        if (status == RefundStatus.SUCCEEDED || status == RefundStatus.FAILED) {
            if (next == RefundStatus.UNKNOWN) {
                return false;
            }
            throw new RefundConflictException("확정된 환불 결과와 다릅니다.");
        }
        status = next;
        updatedAt = now;
        return true;
    }
}
