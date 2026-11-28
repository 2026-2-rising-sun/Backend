package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shoppinglive.commercecore.coupon.dto.CouponSettings;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.entity.CouponOffer;
import com.shoppinglive.commercecore.coupon.entity.IssuedCoupon;
import com.shoppinglive.commercecore.coupon.service.CouponPreviewService.PricedItem;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "COMMERCECORE_TEST_POSTGRES_URL", matches = ".+")
class CouponPreviewPostgresTest extends CouponPostgresTestSupport {
    private static final Instant NOW = Instant.parse("2026-10-09T12:00:00Z");
    private static final String MEMBER = "member";
    private CouponPreviewService previews;

    @BeforeEach
    void setUpPreviewService() {
        previews = new CouponPreviewService(jpa.entities, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("본인 쿠폰을 대상 상품에만 적용하고 예약하지 않는다")
    void appliesDiscountToTargetWithoutReservingCoupon() {
        String couponId = issueCoupon(100, List.of(1L));
        var preview =
                previews.preview(
                        MEMBER,
                        couponId,
                        List.of(
                                new PricedItem("cart:1", 1, 1000),
                                new PricedItem("cart:2", 2, 2000)));

        assertThat(preview.discountAmount()).isEqualTo(100);
        assertThat(preview.payableAmount()).isEqualTo(2900);
        assertThat(preview.itemDiscounts())
                .containsEntry("cart:1", 100L)
                .containsEntry("cart:2", 0L);
        assertCouponRemainsAvailable(couponId);
    }

    @Test
    @DisplayName("다른 회원이 받은 쿠폰은 미리보기에서 찾을 수 없다")
    void rejectsCouponIssuedToAnotherMember() {
        String couponId = issueCoupon(100, List.of(1L));
        var items = List.of(new PricedItem("cart:1", 1, 1000));

        assertThatThrownBy(() -> previews.preview("other-member", couponId, items))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        assertCouponRemainsAvailable(couponId);
    }

    @Test
    @DisplayName("대상 상품이 장바구니에 없으면 쿠폰을 적용할 수 없다")
    void rejectsCartWithoutCouponTarget() {
        String couponId = issueCoupon(100, List.of(1L));
        var items = List.of(new PricedItem("cart:1", 2, 1000));

        assertThatThrownBy(() -> previews.preview(MEMBER, couponId, items))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertCouponRemainsAvailable(couponId);
    }

    @Test
    @DisplayName("2원을 세 항목에 똑같이 나눌 때 앞선 두 장바구니 항목에 1원씩 배분한다")
    void awardsRemainingTwoWonToFirstTwoCartItems() {
        String couponId = issueCoupon(2, List.of(1L, 2L, 3L));
        var preview =
                previews.preview(
                        MEMBER,
                        couponId,
                        List.of(
                                new PricedItem("cart:309", 3, 1000),
                                new PricedItem("cart:205", 2, 1000),
                                new PricedItem("cart:101", 1, 1000)));

        assertThat(preview.discountAmount()).isEqualTo(2);
        assertThat(preview.payableAmount()).isEqualTo(2998);
        assertThat(preview.itemDiscounts())
                .containsEntry("cart:101", 1L)
                .containsEntry("cart:205", 1L)
                .containsEntry("cart:309", 0L);
        assertCouponRemainsAvailable(couponId);
    }

    @Test
    @DisplayName("동률인 장바구니 항목 2와 10 중 숫자가 작은 항목 2에 1원을 배분한다")
    void breaksOneWonTieByNumericCartItemId() {
        String couponId = issueCoupon(1, List.of(1L, 2L, 3L));
        var preview =
                previews.preview(
                        MEMBER,
                        couponId,
                        List.of(
                                new PricedItem("cart:10", 2, 1000),
                                new PricedItem("cart:2", 3, 1000)));

        assertThat(preview.itemDiscounts())
                .containsEntry("cart:2", 1L)
                .containsEntry("cart:10", 0L);
        assertCouponRemainsAvailable(couponId);
    }

    private void assertCouponRemainsAvailable(String couponId) {
        assertThat(
                        jpa.entities
                                .createQuery(
                                        "select c.status from IssuedCoupon c where c.couponId=:id",
                                        String.class)
                                .setParameter("id", couponId)
                                .getSingleResult())
                .isEqualTo("AVAILABLE");
    }

    private String issueCoupon(long fixedDiscount, List<Long> productIds) {
        var settings =
                new CouponSettings(
                        "쿠폰",
                        fixedDiscount,
                        2,
                        NOW.minusSeconds(60),
                        NOW.plusSeconds(3600),
                        NOW.plusSeconds(7200),
                        productIds);
        var coupon = CouponDefinition.create("seller", settings);
        var offer = new CouponOffer(coupon);
        offer.issueAndCheckSoldOut(NOW);
        new TransactionTemplate(jpa.manager)
                .executeWithoutResult(
                        tx -> {
                            jpa.entities.persist(offer);
                            jpa.entities.persist(
                                    new IssuedCoupon(
                                            UUID.randomUUID().toString(),
                                            coupon.id(),
                                            MEMBER,
                                            NOW));
                        });
        return coupon.id();
    }
}
