package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.persistence.*;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** 발급받은 쿠폰을 검증하고 재고를 예약하지 않는 주문서 예상 금액을 계산한다. */
@Service
public class CouponPreviewService {
    public record PricedItem(String key, long productId, long amount) {}

    public record Preview(
            String couponId,
            long discountAmount,
            long payableAmount,
            Map<String, Long> itemDiscounts) {}

    private record Coupon(Long fixedDiscount, String status, Instant startsAt, Instant expiresAt) {}

    private final EntityManager entities;
    private final Clock clock;

    @Autowired
    public CouponPreviewService(EntityManager entities) {
        this(entities, Clock.systemUTC());
    }

    public CouponPreviewService(EntityManager entities, Clock clock) {
        this.entities = entities;
        this.clock = clock;
    }

    public Preview preview(String memberId, String couponId, List<PricedItem> items) {
        return previewAt(memberId, couponId, items, Instant.now(clock));
    }

    public Preview previewAt(String memberId, String couponId, List<PricedItem> items, Instant at) {
        if (memberId == null || memberId.isBlank() || items == null || items.isEmpty()) {
            throw invalid("회원과 주문 항목이 필요합니다.");
        }
        long total = totalAmount(items);
        if (couponId == null) {
            return new Preview(null, 0, total, zeroDiscountsByItemKey(items));
        }
        if (couponId.isBlank() || couponId.length() > 64) {
            throw invalid("쿠폰 식별자를 확인해 주세요.");
        }

        Coupon coupon = availableCoupon(memberId, couponId, at);
        Set<Long> targets =
                new HashSet<>(
                        entities.createQuery(
                                        "select p from CouponOffer c join c.products p where c.id=:id",
                                        Long.class)
                                .setParameter("id", couponId)
                                .getResultList());
        boolean hasTarget = items.stream().anyMatch(item -> targets.contains(item.productId()));
        if (!hasTarget) {
            throw conflict("쿠폰 적용 대상 상품이 없습니다.");
        }
        List<CouponDiscountAllocator.Item> allocationItems =
                items.stream()
                        .map(
                                item ->
                                        new CouponDiscountAllocator.Item(
                                                item.key(),
                                                item.amount(),
                                                targets.contains(item.productId())))
                        .toList();
        Map<String, Long> discountsByItemKey =
                CouponDiscountAllocator.allocate(coupon.fixedDiscount(), allocationItems);
        long discount = discountsByItemKey.values().stream().mapToLong(Long::longValue).sum();
        return new Preview(couponId, discount, total - discount, discountsByItemKey);
    }

    private static long totalAmount(List<PricedItem> items) {
        long total = 0;
        Set<String> keys = new HashSet<>();
        for (PricedItem item : items) {
            if (item == null
                    || item.key() == null
                    || item.key().isBlank()
                    || !keys.add(item.key())
                    || item.productId() < 1
                    || item.amount() < 0) {
                throw invalid("주문 금액 또는 상품을 확인해 주세요.");
            }
            try {
                total = Math.addExact(total, item.amount());
            } catch (ArithmeticException exception) {
                throw invalid("주문 금액이 너무 큽니다.");
            }
        }
        return total;
    }

    private Coupon availableCoupon(String memberId, String couponId, Instant at) {
        Coupon coupon =
                entities
                        .createQuery(
                                """
                    select c.fixedDiscount, m.status, c.startsAt, c.expiresAt
                    from IssuedCoupon m join CouponOffer c on c.id = m.couponId
                    where m.memberId = :member and m.couponId = :id
                    """,
                                Coupon.class)
                        .setParameter("member", memberId)
                        .setParameter("id", couponId)
                        .getResultList()
                        .stream()
                        .findFirst()
                        .orElse(null);
        if (coupon == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "보유 쿠폰을 찾을 수 없습니다.");
        }
        Instant now = at.truncatedTo(ChronoUnit.MICROS);
        if (!"AVAILABLE".equals(coupon.status())
                || now.isBefore(coupon.startsAt())
                || !now.isBefore(coupon.expiresAt())) {
            throw conflict("사용할 수 없는 쿠폰입니다.");
        }
        return coupon;
    }

    private static Map<String, Long> zeroDiscountsByItemKey(List<PricedItem> items) {
        return items.stream()
                .collect(
                        java.util.stream.Collectors.toUnmodifiableMap(PricedItem::key, item -> 0L));
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.INVALID_REQUEST, message);
    }

    private static BusinessException conflict(String message) {
        return new BusinessException(ErrorCode.CONFLICT, message);
    }
}
