package com.shoppinglive.commercecore.coupon.entity;

import com.shoppinglive.commercecore.coupon.dto.RegisterCouponRequest;
import com.shoppinglive.commercecore.coupon.exception.InvalidCouponException;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "coupon_definition")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CouponDefinition {
    @Id @Getter private String couponId;
    private String sellerId;
    private String name;
    @Getter private long fixedDiscount;
    private int issuanceLimit;
    private int issuedCount;
    private Instant startsAt;
    private Instant endsAt;
    private Instant expiresAt;
    private Instant createdAt;
    private Instant updatedAt;

    public CouponDefinition(String sellerId, RegisterCouponRequest request, Instant now) {
        if (sellerId == null
                || sellerId.isBlank()
                || sellerId.length() > 36
                || request.name() == null
                || request.name().isBlank()
                || request.name().length() > 100
                || request.fixedDiscount() <= 0
                || request.issuanceLimit() <= 0) {
            throw new InvalidCouponException("쿠폰 판매자, 이름, 할인액과 발급 한도를 확인해 주세요.");
        }
        if (request.startsAt() == null
                || request.endsAt() == null
                || request.expiresAt() == null
                || !request.startsAt().isBefore(request.endsAt())
                || request.expiresAt().isBefore(request.endsAt())) {
            throw new InvalidCouponException("쿠폰 발급 기간과 사용 기한을 확인해 주세요.");
        }
        couponId = UUID.randomUUID().toString();
        this.sellerId = sellerId;
        name = request.name();
        fixedDiscount = request.fixedDiscount();
        issuanceLimit = request.issuanceLimit();
        startsAt = request.startsAt();
        endsAt = request.endsAt();
        expiresAt = request.expiresAt();
        createdAt = updatedAt = now;
    }

    public void issue(Instant now) {
        if (now.isBefore(startsAt) || !now.isBefore(endsAt) || issuedCount >= issuanceLimit) {
            throw new InvalidCouponException("발급 기간이 지났거나 발급 가능한 쿠폰이 없습니다.");
        }
        issuedCount++;
        updatedAt = now;
    }

    public long discountFor(long unitPrice, int quantity, Instant now) {
        if (now.isBefore(startsAt) || !now.isBefore(expiresAt)) {
            throw new InvalidCouponException("쿠폰 사용 기간을 확인해 주세요.");
        }
        return Math.min(fixedDiscount, Math.multiplyExact(unitPrice, (long) quantity));
    }
}
