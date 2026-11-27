package com.shoppinglive.commercecore.coupon.entity;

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

    public static CouponDefinition create(
            String sellerId,
            String name,
            long discount,
            int limit,
            Instant start,
            Instant end,
            Instant expiration,
            List<Long> products) {
        validate(name, discount, limit, start, end, expiration, products);
        Instant storedStart = start.truncatedTo(ChronoUnit.MICROS);
        Instant storedEnd = end.truncatedTo(ChronoUnit.MICROS);
        Instant storedExpiration = expiration.truncatedTo(ChronoUnit.MICROS);
        // DB 정밀도로 변환한 뒤에도 시작·종료 시각의 대소 관계가 유효해야 한다.
        validate(name, discount, limit, storedStart, storedEnd, storedExpiration, products);
        return new CouponDefinition(
                UUID.randomUUID().toString(),
                sellerId,
                name,
                discount,
                limit,
                0,
                storedStart,
                storedEnd,
                storedExpiration,
                0,
                products);
    }

    public static void validate(
            String name,
            long discount,
            int limit,
            Instant start,
            Instant end,
            Instant expiration,
            List<Long> products) {
        requireDetails(name, discount, limit);
        requireSchedule(start, end, expiration);
        requireTargets(products);
    }

    private static void requireDetails(String name, long discount, int limit) {
        if (name == null
                || name.isBlank()
                || name.length() > 100
                || discount <= 0
                || limit < 1
                || limit > 10000) {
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
