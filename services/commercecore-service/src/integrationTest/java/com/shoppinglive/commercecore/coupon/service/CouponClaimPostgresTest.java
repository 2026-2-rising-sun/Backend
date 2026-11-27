package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.entity.CouponOffer;
import com.shoppinglive.commercecore.coupon.event.CouponDisplayEventPublisher;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

class CouponClaimPostgresTest extends CouponPostgresTestSupport {

    private CouponClaimService claims;

    @BeforeEach
    void setUpClaimService() {
        claims =
                new CouponClaimService(
                        jpa.entities, jpa.manager, mock(CouponDisplayEventPublisher.class));
    }

    private void seedClaimableCoupon(int issuanceLimit) {
        Instant now = Instant.now();
        var offer =
                new CouponOffer(
                        new CouponDefinition(
                                "coupon",
                                "seller",
                                "쿠폰",
                                100,
                                issuanceLimit,
                                0,
                                now.minusSeconds(60),
                                now.plusSeconds(3600),
                                now.plusSeconds(3600),
                                0,
                                List.of(1L)));
        new TransactionTemplate(jpa.manager)
                .executeWithoutResult(tx -> jpa.entities.persist(offer));
    }

    private int issuedCount() {
        return jpa.entities
                .createQuery(
                        "select c.issuedCount from CouponOffer c where c.id = 'coupon'",
                        Integer.class)
                .getSingleResult();
    }

    private List<String> claimConcurrently(IntFunction<String> memberIdForAttempt) {
        var ready = new CountDownLatch(20);
        var go = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(20)) {
            var futures =
                    IntStream.range(0, 20)
                            .mapToObj(
                                    i ->
                                            executor.submit(
                                                    () -> {
                                                        ready.countDown();
                                                        go.await();
                                                        try {
                                                            return claims.claim(
                                                                            memberIdForAttempt
                                                                                    .apply(i),
                                                                            "coupon")
                                                                    .coupon()
                                                                    .id();
                                                        } catch (BusinessException error) {
                                                            assertThat(error.errorCode())
                                                                    .isEqualTo(ErrorCode.CONFLICT);
                                                            return null;
                                                        }
                                                    }))
                            .toList();
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                go.countDown();
                return futures.stream()
                        .map(
                                f -> {
                                    try {
                                        return f.get(20, TimeUnit.SECONDS);
                                    } catch (Exception error) {
                                        throw new AssertionError(error);
                                    }
                                })
                        .filter(java.util.Objects::nonNull)
                        .toList();
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new AssertionError(error);
            } finally {
                go.countDown();
            }
        }
    }

    @DisplayName("20명이 마지막 쿠폰을 동시에 수령하면 한 명만 성공한다")
    @Test
    void finalCouponHasExactlyOneWinnerAcrossTwentyMembers() {
        seedClaimableCoupon(1);
        assertThat(claimConcurrently(i -> "member-" + i)).hasSize(1);
        assertThat(issuedCount()).isEqualTo(1);
        assertThat(
                        jpa.entities
                                .createQuery("select count(c) from IssuedCoupon c", Long.class)
                                .getSingleResult())
                .isEqualTo(1L);
    }

    @DisplayName("같은 회원의 동시 수령은 쿠폰 한 장만 발급하고 수량을 추가 차감하지 않는다")
    @Test
    void sameMemberConcurrentClaimsReturnOneReceiptWithoutConsumingExtraQuantity() {
        seedClaimableCoupon(10000);
        var issuedCouponIds = claimConcurrently(i -> "member");
        assertThat(issuedCouponIds).hasSize(20);
        assertThat(issuedCouponIds.stream().distinct()).hasSize(1);
        assertThat(issuedCount()).isEqualTo(1);
    }

    @DisplayName("DB 오류가 나면 발급 수량을 롤백하고 재수령을 허용한다")
    @Test
    void databaseFailureRollsBackCounterAndAllowsRetry() {
        seedClaimableCoupon(1);
        jpa.execute(
                "ALTER TABLE member_coupon ADD CONSTRAINT reject_member CHECK (member_id <> 'member')");
        assertThatThrownBy(() -> claims.claim("member", "coupon"))
                .isInstanceOf(jakarta.persistence.PersistenceException.class);
        assertThat(issuedCount()).isZero();
        jpa.execute("ALTER TABLE member_coupon DROP CONSTRAINT reject_member");
        assertThat(claims.claim("member", "coupon").created()).isTrue();
    }
}
