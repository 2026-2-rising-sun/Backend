package com.shoppinglive.commercecore.coupon.entity;

import com.shoppinglive.commercecore.coupon.exception.InvalidCouponException;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "member_coupon")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MemberCoupon {
    @Id @Getter private String id;
    @Getter private String couponId;

    @JdbcTypeCode(SqlTypes.VARCHAR)
    private UUID memberId;

    private String status;
    private Instant createdAt;
    private Instant updatedAt;

    public MemberCoupon(String couponId, UUID memberId, Instant now) {
        this.id = UUID.randomUUID().toString();
        this.couponId = couponId;
        this.memberId = memberId;
        status = "AVAILABLE";
        createdAt = updatedAt = now;
    }

    public void requireAvailable() {
        requireStatus("AVAILABLE");
    }

    public void reserve(Instant now) {
        requireAvailable();
        status = "RESERVED";
        updatedAt = now;
    }

    public void confirmUse(Instant now) {
        requireStatus("RESERVED");
        status = "USED";
        updatedAt = now;
    }

    public void release(Instant now) {
        requireStatus("RESERVED");
        status = "AVAILABLE";
        updatedAt = now;
    }

    private void requireStatus(String expected) {
        if (!status.equals(expected)) {
            throw new InvalidCouponException("쿠폰의 현재 상태에서는 요청을 처리할 수 없습니다.");
        }
    }

    public void restore(Instant now) {
        requireStatus("USED");
        status = "AVAILABLE";
        updatedAt = now;
    }
}
