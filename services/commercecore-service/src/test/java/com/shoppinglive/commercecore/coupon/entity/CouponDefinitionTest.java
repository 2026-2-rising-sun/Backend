package com.shoppinglive.commercecore.coupon.entity;

import static org.assertj.core.api.Assertions.*;

import com.shoppinglive.commercecore.coupon.dto.RegisterCouponRequest;
import com.shoppinglive.commercecore.coupon.exception.InvalidCouponException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.*;

class CouponDefinitionTest {
    private static final UUID SELLER_ID = UUID.fromString("3f2a1c00-0000-4000-8000-000000000001");

    private final Instant start = Instant.parse("2026-12-13T00:00:00Z");

    private CouponDefinition create(int limit, Instant end, Instant expiry) {
        return new CouponDefinition(
                SELLER_ID,
                new RegisterCouponRequest("정액 할인", 2000, limit, start, end, expiry, List.of(1L)),
                start);
    }

    @Test
    @DisplayName("발급 시작부터 발급하고 마감 시각부터 새 발급을 거절한다")
    void issueWindow() {
        var end = start.plusSeconds(60);
        var coupon = create(10, end, end.plusSeconds(60));
        assertThatThrownBy(() -> coupon.issue(start.minusNanos(1)))
                .isInstanceOf(InvalidCouponException.class);
        coupon.issue(start);
        assertThatThrownBy(() -> coupon.issue(end)).isInstanceOf(InvalidCouponException.class);
        assertThat(coupon.discountFor(500, 2, end)).isEqualTo(1000);
        assertThatThrownBy(() -> coupon.discountFor(500, 2, end.plusSeconds(60)))
                .isInstanceOf(InvalidCouponException.class);
    }

    @Test
    @DisplayName("기존 발급 한도와 최대 발급 기간을 적용하고 DB에서 구분할 수 없는 기간을 거절한다")
    void rejectsInvalidPolicy() {
        var end = start.plus(Duration.ofDays(30));
        assertThatNoException().isThrownBy(() -> create(10000, end, end));
        assertThatThrownBy(() -> create(10001, end, end))
                .isInstanceOf(InvalidCouponException.class);
        assertThatThrownBy(() -> create(1, end.plusSeconds(1), end.plusSeconds(1)))
                .isInstanceOf(InvalidCouponException.class);
        assertThatThrownBy(() -> create(1, start.plusNanos(1), end))
                .isInstanceOf(InvalidCouponException.class);
    }
}
