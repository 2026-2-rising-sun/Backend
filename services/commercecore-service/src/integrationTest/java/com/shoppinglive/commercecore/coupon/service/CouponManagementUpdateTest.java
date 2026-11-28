package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.*;

import com.shoppinglive.commercecore.coupon.dto.CouponSettings;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.product.dto.ProductSnapshot;
import com.shoppinglive.commercecore.product.service.InMemoryProductLookupStub;
import com.shoppinglive.commercecore.support.CommerceCoreSecurityTestSupport;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(
        properties =
                "spring.datasource.url=jdbc:h2:mem:coupon_management_update;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class CouponManagementUpdateTest extends CommerceCoreSecurityTestSupport {
    @Autowired CouponCreationService creation;
    @Autowired CouponManagementService management;
    @Autowired InMemoryProductLookupStub products;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM coupon_target");
        jdbc.update("DELETE FROM coupon_definition");
        products.clear();
    }

    @Test
    @DisplayName("이전 버전으로 다시 수정하면 먼저 저장한 설정이 유지된다")
    void staleVersionPreservesFirstEdit() {
        Instant startsAt = Instant.now().plusSeconds(3600);
        var coupon = createCoupon(startsAt);
        Instant endsAt = coupon.endsAt();
        var firstEdit =
                new CouponSettings("edited", 200L, 2, startsAt, endsAt, endsAt, List.of(1L));
        var staleEdit = new CouponSettings("stale", 300L, 3, startsAt, endsAt, endsAt, List.of(1L));

        var edited = management.update(SELLER, coupon.id(), 0, firstEdit);
        assertThat(edited.version()).isEqualTo(1);
        assertThat(edited.name()).isEqualTo("edited");
        assertThat(edited.fixedDiscount()).isEqualTo(200);
        assertThatThrownBy(() -> management.update(SELLER, coupon.id(), 0, staleEdit))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(management.get(SELLER, coupon.id())).isEqualTo(edited);
    }

    @Test
    @DisplayName("행사가 이미 시작되면 현재 버전으로 요청해도 원래 설정이 유지된다")
    void startedOfferRejectsEditAtCurrentVersion() {
        var coupon = createCoupon(Instant.now().minusSeconds(60));
        Instant proposedStart = Instant.now().plusSeconds(3600);
        Instant proposedEnd = proposedStart.plusSeconds(3600);
        var lateEdit =
                new CouponSettings(
                        "late", 300L, 3, proposedStart, proposedEnd, proposedEnd, List.of(1L));

        assertThatThrownBy(() -> management.update(SELLER, coupon.id(), coupon.version(), lateEdit))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(management.get(SELLER, coupon.id())).isEqualTo(coupon);
    }

    private CouponDefinition createCoupon(Instant startsAt) {
        Instant endsAt = startsAt.plusSeconds(3600);
        products.register(new ProductSnapshot(1L, "상품", null, SELLER));
        return creation.create(
                SELLER,
                new CouponSettings("original", 100L, 1, startsAt, endsAt, endsAt, List.of(1L)));
    }

    @DisplayName("같은 버전의 동시 수정은 한 요청만 성공한다")
    @Test
    void concurrentUpdatesWithSameVersionHaveExactlyOneWinner() throws Exception {
        var coupon = createCoupon(Instant.now().plusSeconds(3600));
        var ready = new CountDownLatch(2);
        var startUpdates = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var attempts = new ArrayList<Future<Boolean>>();
            for (String name : List.of("first", "second")) {
                attempts.add(
                        executor.submit(
                                () -> {
                                    ready.countDown();
                                    startUpdates.await();
                                    return tryUpdateVersionZero(coupon, name);
                                }));
            }
            try {
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            } finally {
                startUpdates.countDown();
            }
            boolean firstUpdated = attempts.get(0).get();
            boolean secondUpdated = attempts.get(1).get();
            assertThat(List.of(firstUpdated, secondUpdated)).containsExactlyInAnyOrder(true, false);
        }
        assertThat(management.get(SELLER, coupon.id()).version()).isEqualTo(1);
    }

    private boolean tryUpdateVersionZero(CouponDefinition coupon, String name) {
        try {
            management.update(
                    SELLER,
                    coupon.id(),
                    0,
                    new CouponSettings(
                            name,
                            200L,
                            2,
                            coupon.startsAt(),
                            coupon.endsAt(),
                            coupon.expiresAt(),
                            List.of(1L)));
            return true;
        } catch (BusinessException conflict) {
            assertThat(conflict.errorCode()).isEqualTo(ErrorCode.CONFLICT);
            return false;
        }
    }
}
