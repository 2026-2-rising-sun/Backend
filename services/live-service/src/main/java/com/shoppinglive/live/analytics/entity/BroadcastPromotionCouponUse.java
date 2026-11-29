package com.shoppinglive.live.analytics.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/** 테이블 정의만 맡는다. 같은 회원의 프로모션 쿠폰 사용은 첫 결제 묶음 한 건만 남긴다. */
@Entity
@Table(name = "broadcast_promotion_coupon_use")
@IdClass(BroadcastPromotionCouponUse.Key.class)
public class BroadcastPromotionCouponUse {
    @Id
    @Column(name = "promotion_id", nullable = false)
    private Long promotionId;

    @Id
    @Column(name = "member_id", nullable = false, length = 36)
    private String memberId;

    @Column(name = "payment_group_number", nullable = false, length = 64)
    private String paymentGroupNumber;

    @Column(name = "used_at", nullable = false)
    private Instant usedAt;

    protected BroadcastPromotionCouponUse() {}

    public static class Key implements Serializable {
        public Long promotionId;
        public String memberId;

        public Key() {}

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Key key)) {
                return false;
            }
            return Objects.equals(promotionId, key.promotionId)
                    && Objects.equals(memberId, key.memberId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(promotionId, memberId);
        }
    }
}
