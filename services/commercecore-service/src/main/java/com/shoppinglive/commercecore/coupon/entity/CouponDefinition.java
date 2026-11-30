package com.shoppinglive.commercecore.coupon.entity;

import com.shoppinglive.commercecore.coupon.dto.CouponSettings;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

public record CouponDefinition(
        String id,
        String sellerId,
        String name,
        long fixedDiscount,
        int issuanceLimit,
        int issuedCount,
        Instant startsAt,
        Instant endsAt,
        Instant expiresAt,
        long version,
        List<Long> productIds) {
    public CouponDefinition {
        productIds = List.copyOf(productIds);
    }

    public static CouponDefinition create(String sellerId, CouponSettings requested) {
        CouponSettings settings = validate(requested);
        return new CouponDefinition(
                UUID.randomUUID().toString(),
                sellerId,
                settings.name(),
                settings.fixedDiscount(),
                settings.issuanceLimit(),
                0,
                settings.startsAt(),
                settings.endsAt(),
                settings.expiresAt(),
                0,
                settings.productIds());
    }

    CouponSettings settings() {
        return new CouponSettings(
                name, fixedDiscount, issuanceLimit, startsAt, endsAt, expiresAt, productIds);
    }

    public static CouponSettings validate(CouponSettings settings) {
        requireDetails(settings);
        requireSchedule(settings.startsAt(), settings.endsAt(), settings.expiresAt());
        requireTargets(settings.productIds());
        Instant startsAt = settings.startsAt().truncatedTo(ChronoUnit.MICROS);
        Instant endsAt = settings.endsAt().truncatedTo(ChronoUnit.MICROS);
        // 마이크로초 단위로 저장해도 시작과 종료가 구분되어야 한다.
        if (!startsAt.isBefore(endsAt)) throw invalidDefinition();
        return new CouponSettings(
                settings.name(),
                settings.fixedDiscount(),
                settings.issuanceLimit(),
                startsAt,
                endsAt,
                settings.expiresAt().truncatedTo(ChronoUnit.MICROS),
                List.copyOf(settings.productIds()));
    }

    private static void requireDetails(CouponSettings settings) {
        if (settings == null
                || settings.name() == null
                || settings.name().isBlank()
                || settings.name().length() > 100
                || settings.fixedDiscount() == null
                || settings.fixedDiscount() <= 0
                || settings.issuanceLimit() == null
                || settings.issuanceLimit() < 1
                || settings.issuanceLimit() > 10000) {
            throw invalidDefinition();
        }
    }

    private static void requireSchedule(Instant start, Instant end, Instant expiration) {
        if (start == null
                || end == null
                || expiration == null
                || !start.isBefore(end)
                || start.isBefore(Instant.parse("0001-01-01T00:00:00Z"))
                || expiration.isAfter(Instant.parse("9999-12-31T23:59:59.999999Z"))
                || Duration.between(start, end).compareTo(Duration.ofHours(720)) > 0
                || expiration.isBefore(end)) {
            throw invalidDefinition();
        }
    }

    private static void requireTargets(List<Long> products) {
        if (products == null
                || products.isEmpty()
                || products.stream().anyMatch(id -> id == null || id <= 0)
                || new HashSet<>(products).size() != products.size()) {
            throw invalidDefinition();
        }
    }

    private static BusinessException invalidDefinition() {
        return new BusinessException(ErrorCode.INVALID_REQUEST, "쿠폰 금액·수량·기간·대상 상품을 확인해 주세요.");
    }
}
