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
    public enum Status {
        AVAILABLE,
        RESERVED,
        USED
    }

    @Id @Getter private String id;
    @Getter private String couponId;

    @JdbcTypeCode(SqlTypes.VARCHAR)
    private UUID memberId;

    @Enumerated(EnumType.STRING)
    private Status status;

    private Instant createdAt;
    private Instant updatedAt;

    public MemberCoupon(String couponId, UUID memberId, Instant now) {
        this.id = UUID.randomUUID().toString();
        this.couponId = couponId;
        this.memberId = memberId;
        status = Status.AVAILABLE;
        createdAt = updatedAt = now;
    }

    public void requireAvailable() {
        requireStatus(Status.AVAILABLE);
    }

    public void reserve(Instant now) {
        requireAvailable();
        status = Status.RESERVED;
        updatedAt = now;
    }

    public void confirmUse(Instant now) {
        requireStatus(Status.RESERVED);
        status = Status.USED;
        updatedAt = now;
    }

    public void release(Instant now) {
        requireStatus(Status.RESERVED);
        status = Status.AVAILABLE;
        updatedAt = now;
    }

    private void requireStatus(Status expected) {
        if (status != expected) {
            throw new InvalidCouponException("쿠폰의 현재 상태에서는 요청을 처리할 수 없습니다.");
        }
    }

    public void restore(Instant now) {
        requireStatus(Status.USED);
        status = Status.AVAILABLE;
        updatedAt = now;
    }
}
