package com.shoppinglive.commercecore.coupon.entity;

import com.shoppinglive.commercecore.coupon.dto.CouponDisplaySnapshot;
import com.shoppinglive.common.core.*;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.*;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.ColumnDefault;

@Entity
@Table(name = "coupon_definition")
public class CouponOffer {
    @Id private String id;
    private String sellerId;
    private String name;
    private long fixedDiscount;
    private int issuanceLimit;

    @ColumnDefault("0")
    private int issuedCount;

    private Instant startsAt;
    private Instant endsAt;
    private Instant expiresAt;
    private Instant createdAt;

    @ColumnDefault("0")
    private long version;

    @ColumnDefault("1")
    private long snapshotVersion = 1;

    @ElementCollection
    @CollectionTable(name = "coupon_target", joinColumns = @JoinColumn(name = "coupon_id"))
    @Column(name = "product_id")
    @BatchSize(size = 100)
    private Set<Long> products = new HashSet<>();

    protected CouponOffer() {}

    public CouponOffer(CouponDefinition coupon) {
        id = coupon.id();
        sellerId = coupon.sellerId();
        createdAt = Instant.now();
        configure(
                coupon.name(),
                coupon.fixedDiscount(),
                coupon.issuanceLimit(),
                coupon.startsAt(),
                coupon.endsAt(),
                coupon.expiresAt(),
                coupon.productIds());
    }

    public void revise(
            long expected,
            String name,
            long discount,
            int limit,
            Instant start,
            Instant end,
            Instant expiry,
            List<Long> products) {
        if (!Instant.now().isBefore(startsAt))
            throw new BusinessException(ErrorCode.CONFLICT, "발급 시작 이후 설정을 변경할 수 없습니다.");
        if (version != expected)
            throw new BusinessException(ErrorCode.CONFLICT, "쿠폰 설정이 먼저 변경되었습니다.");
        if (limit < issuedCount)
            throw new BusinessException(ErrorCode.CONFLICT, "이미 발급한 수량보다 줄일 수 없습니다.");
        configure(name, discount, limit, start, end, expiry, products);
        version++;
        snapshotVersion++;
    }

    private void configure(
            String name,
            long discount,
            int limit,
            Instant start,
            Instant end,
            Instant expiry,
            List<Long> products) {
        this.name = name;
        fixedDiscount = discount;
        issuanceLimit = limit;
        startsAt = start;
        endsAt = end;
        expiresAt = expiry;
        this.products.clear();
        this.products.addAll(products);
    }

    public void requireOwner(String seller) {
        if (!sellerId.equals(seller))
            throw new BusinessException(ErrorCode.FORBIDDEN, "본인 쿠폰만 관리할 수 있습니다.");
    }

    public boolean issue(Instant now) {
        if (now.isBefore(startsAt)
                || !now.isBefore(endsAt)
                || !now.isBefore(expiresAt)
                || issuedCount >= issuanceLimit)
            throw new BusinessException(ErrorCode.CONFLICT, "발급 기간이 아니거나 수량이 소진되었습니다.");
        issuedCount++;
        if (issuedCount < issuanceLimit) return false;
        snapshotVersion++;
        return true;
    }

    public CouponDefinition definition() {
        return new CouponDefinition(
                id,
                sellerId,
                name,
                fixedDiscount,
                issuanceLimit,
                issuedCount,
                startsAt,
                endsAt,
                expiresAt,
                version,
                products.stream().sorted().toList());
    }

    public CouponDisplaySnapshot snapshot() {
        return new CouponDisplaySnapshot(
                id,
                snapshotVersion,
                name,
                fixedDiscount,
                products.stream().sorted().toList(),
                startsAt,
                endsAt,
                expiresAt,
                issuedCount >= issuanceLimit);
    }
}
