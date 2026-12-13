package com.shoppinglive.commercecore.coupon.entity;

import jakarta.persistence.*;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "member_coupon")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MemberCoupon {
    @Id @Getter private String id;
    @Getter private String couponId;
    private String memberId;
    private String status;
    private Instant createdAt;
    private Instant updatedAt;

    public MemberCoupon(String couponId, String memberId, Instant now) {
        this.id = UUID.randomUUID().toString();
        this.couponId = couponId;
        this.memberId = memberId;
        status = "AVAILABLE";
        createdAt = updatedAt = now;
    }
}
