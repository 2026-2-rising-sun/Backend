package com.shoppinglive.commercecore.coupon.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(
        name = "member_coupon",
        uniqueConstraints = @UniqueConstraint(columnNames = {"coupon_id", "member_id"}))
public class IssuedCoupon {
    @Id private String id;

    @Column(name = "coupon_id")
    private String couponId;

    @Column(name = "member_id")
    private String memberId;

    private String status;
    private Instant claimedAt;

    @Column(insertable = false)
    private Long usedPaymentGroupId;

    protected IssuedCoupon() {}

    public IssuedCoupon(String id, String couponId, String memberId, Instant claimedAt) {
        this.id = id;
        this.couponId = couponId;
        this.memberId = memberId;
        this.claimedAt = claimedAt;
        status = "AVAILABLE";
    }
}
