package com.shoppinglive.commercecore.coupon.entity;

import com.shoppinglive.commercecore.coupon.dto.RegisterCouponRequest;
import com.shoppinglive.commercecore.coupon.exception.CouponNotClaimableException;
import com.shoppinglive.commercecore.coupon.exception.InvalidCouponException;
import jakarta.persistence.*;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "coupon_definition")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CouponDefinition {
    @Id private String couponId;

    @JdbcTypeCode(SqlTypes.VARCHAR)
    private UUID sellerId;

    private String name;
    private long fixedDiscount;
    private int issuanceLimit;
    private int issuedCount;
    private Instant startsAt;
    private Instant endsAt;
    private Instant expiresAt;
    private Instant createdAt;
    private Instant updatedAt;

    public CouponDefinition(UUID sellerId, RegisterCouponRequest request, Instant now) {
        if (sellerId == null
                || request == null
                || request.name() == null
                || request.name().isBlank()
                || request.name().length() > 100
                || request.fixedDiscount() <= 0
                || request.issuanceLimit() <= 0
                || request.issuanceLimit() > 10_000) {
            throw new InvalidCouponException("쿠폰 판매자, 이름, 할인액과 발급 한도를 확인해 주세요.");
        }
        if (request.startsAt() == null
                || request.endsAt() == null
                || request.expiresAt() == null
                || request.startsAt().isBefore(Instant.parse("0001-01-01T00:00:00Z"))
                || request.expiresAt().isAfter(Instant.parse("9999-12-31T23:59:59.999999Z"))
                || Duration.between(request.startsAt(), request.endsAt())
                                .compareTo(Duration.ofDays(30))
                        > 0
                || !request.startsAt()
                        .truncatedTo(ChronoUnit.MICROS)
                        .isBefore(request.endsAt().truncatedTo(ChronoUnit.MICROS))
                || request.expiresAt().isBefore(request.endsAt())) {
            throw new InvalidCouponException("쿠폰 발급 기간과 사용 기한을 확인해 주세요.");
        }
        couponId = UUID.randomUUID().toString();
        this.sellerId = sellerId;
        name = request.name();
        fixedDiscount = request.fixedDiscount();
        issuanceLimit = request.issuanceLimit();
        startsAt = request.startsAt().truncatedTo(ChronoUnit.MICROS);
        endsAt = request.endsAt().truncatedTo(ChronoUnit.MICROS);
        expiresAt = request.expiresAt().truncatedTo(ChronoUnit.MICROS);
        createdAt = updatedAt = now;
    }

    public void issue(Instant now) {
        if (!isClaimPeriod(now)) {
            throw new CouponNotClaimableException(
                    CouponNotClaimableException.Reason.OUTSIDE_PERIOD);
        }
        if (isSoldOut()) {
            throw new CouponNotClaimableException(CouponNotClaimableException.Reason.SOLD_OUT);
        }
        issuedCount++;
        updatedAt = now;
    }

    /** 발급 시작은 포함하고 종료는 제외한다. */
    public boolean isClaimPeriod(Instant now) {
        return !now.isBefore(startsAt) && now.isBefore(endsAt);
    }

    public boolean isSoldOut() {
        return issuedCount >= issuanceLimit;
    }

    public long discountFor(long unitPrice, int quantity, Instant now) {
        if (now.isBefore(startsAt) || !now.isBefore(expiresAt)) {
            throw new InvalidCouponException("쿠폰 사용 기간을 확인해 주세요.");
        }
        return Math.min(fixedDiscount, Math.multiplyExact(unitPrice, (long) quantity));
    }
}
