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

    /** 이미 같은 결과로 확정됐으면 false를 반환한다. 확정된 결과는 바꿀 수 없다. */
    public boolean applyResult(RefundStatus result, Instant now) {
        if (result == RefundStatus.PENDING) {
            throw new IllegalArgumentException("확정된 환불 결과가 필요합니다.");
        }
        if (status == result) {
            return false;
        }
        if (status != RefundStatus.PENDING) {
            throw new RefundConflictException("확정된 환불 결과와 다릅니다.");
        }
        status = result;
        updatedAt = now;
        return true;
    }
}
