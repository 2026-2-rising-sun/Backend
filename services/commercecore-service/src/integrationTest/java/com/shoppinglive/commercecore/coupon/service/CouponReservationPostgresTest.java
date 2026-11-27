package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.entity.CouponOffer;
import com.shoppinglive.commercecore.coupon.entity.IssuedCoupon;
import com.shoppinglive.common.core.BusinessException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

class CouponReservationPostgresTest extends CouponPostgresTestSupport {
    private static final String COUPON = "coupon-reservation";
    private static final String MEMBER = "member";

    private TransactionTemplate transactions;
    private CouponReservationService reservations;

    @BeforeEach
    void issueAvailableCoupon() {
        transactions = new TransactionTemplate(jpa.manager);
        reservations = new CouponReservationService(jpa.entities);
        Instant now = Instant.now();
        var offer =
                new CouponOffer(
                        new CouponDefinition(
                                COUPON,
                                "seller",
                                "쿠폰",
                                100,
                                2,
                                0,
                                now.minusSeconds(60),
                                now.plusSeconds(3600),
                                now.plusSeconds(7200),
                                0,
                                List.of()));
        offer.issue(now);
        transactions.executeWithoutResult(
                tx -> {
                    jpa.entities.persist(offer);
                    jpa.entities.persist(
                            new IssuedCoupon(UUID.randomUUID().toString(), COUPON, MEMBER, now));
                });
    }

    @DisplayName("동시 쿠폰 예약은 한 요청만 성공하고 상태 전이를 원자적으로 처리한다")
    @Test
    void oneConcurrentReservationWinsAndTransitionsAreAtomic() {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var results =
                    java.util.stream.IntStream.range(0, 2)
                            .mapToObj(
                                    index ->
                                            executor.submit(
                                                    () -> {
                                                        ready.countDown();
                                                        if (!start.await(5, TimeUnit.SECONDS)) {
                                                            throw new IllegalStateException(
                                                                    "쿠폰 동시 예약이 시작되지 않았습니다.");
                                                        }
                                                        try {
                                                            return transactions.execute(
                                                                    status -> {
                                                                        reservations.reserve(
                                                                                MEMBER, COUPON);
                                                                        return true;
                                                                    });
                                                        } catch (BusinessException conflict) {
                                                            return false;
                                                        }
                                                    }))
                            .toList();
            try {
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(exception);
            }
            start.countDown();
            assertThat(
                            results.stream()
                                    .map(
                                            future -> {
                                                try {
                                                    return future.get(10, TimeUnit.SECONDS);
                                                } catch (Exception exception) {
                                                    throw new RuntimeException(exception);
                                                }
                                            })
                                    .filter(Boolean.TRUE::equals)
                                    .count())
                    .isEqualTo(1);
        }

        assertThat(issuedCouponStatus()).isEqualTo("RESERVED");
        transactions.executeWithoutResult(status -> reservations.release(MEMBER, COUPON));
        assertThat(issuedCouponStatus()).isEqualTo("AVAILABLE");
        transactions.executeWithoutResult(status -> reservations.reserve(MEMBER, COUPON));
        transactions.executeWithoutResult(
                status -> reservations.confirmForOrder(MEMBER, COUPON, 42L));
        assertThat(issuedCouponStatus()).isEqualTo("USED");
        assertThatThrownBy(
                        () ->
                                transactions.executeWithoutResult(
                                        status -> reservations.reserve(MEMBER, COUPON)))
                .isInstanceOf(BusinessException.class);
    }

    @DisplayName("호출 트랜잭션이 롤백되면 쿠폰 예약도 롤백한다")
    @Test
    void reservationRollsBackWithItsCallerTransaction() {
        transactions.executeWithoutResult(
                status -> {
                    reservations.reserve(MEMBER, COUPON);
                    status.setRollbackOnly();
                });
        assertThat(issuedCouponStatus()).isEqualTo("AVAILABLE");
    }

    @DisplayName("행사 종료 후에도 수령한 쿠폰은 예약할 수 있지만 쿠폰 만료 후에는 거절한다")
    @Test
    void claimedCouponCanBeReservedAfterEventEndsButNotAfterCouponExpiry() {
        Instant now = Instant.now();
        transactions.executeWithoutResult(
                tx ->
                        jpa.entities
                                .createQuery(
                                        "update CouponOffer set endsAt=:end,expiresAt=:expiry where id=:id")
                                .setParameter("end", now.minusSeconds(60))
                                .setParameter("expiry", now.plusSeconds(3600))
                                .setParameter("id", COUPON)
                                .executeUpdate());

        transactions.executeWithoutResult(status -> reservations.reserve(MEMBER, COUPON));
        assertThat(issuedCouponStatus()).isEqualTo("RESERVED");

        transactions.executeWithoutResult(status -> reservations.release(MEMBER, COUPON));
        transactions.executeWithoutResult(
                tx ->
                        jpa.entities
                                .createQuery(
                                        "update CouponOffer set expiresAt=:expiry where id=:id")
                                .setParameter("expiry", now.minusSeconds(1))
                                .setParameter("id", COUPON)
                                .executeUpdate());
        assertThatThrownBy(
                        () ->
                                transactions.executeWithoutResult(
                                        status -> reservations.reserve(MEMBER, COUPON)))
                .isInstanceOf(BusinessException.class);
    }

    private String issuedCouponStatus() {
        return jpa.entities
                .createQuery(
                        "select c.status from IssuedCoupon c where c.memberId=:member and c.couponId=:coupon",
                        String.class)
                .setParameter("member", MEMBER)
                .setParameter("coupon", COUPON)
                .getSingleResult();
    }
}
