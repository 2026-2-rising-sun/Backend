package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.shoppinglive.commercecore.coupon.entity.CouponOffer;
import com.shoppinglive.commercecore.coupon.event.CouponDisplayEventPublisher;
import com.shoppinglive.commercecore.product.dto.ProductSnapshot;
import com.shoppinglive.commercecore.product.service.ProductLookup;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CouponManagementPostgresTest extends CouponPostgresTestSupport {

    private ProductLookup products() {
        return id -> {
            if (List.of(1L, 2L).contains(id)) {
                return Optional.of(new ProductSnapshot(id, "상품", null, "seller"));
            }
            return Optional.empty();
        };
    }

    @DisplayName("동시에 수정되어도 쿠폰 상세의 정의와 대상 상품은 같은 스냅샷을 유지한다")
    @Test
    void detailKeepsDefinitionAndTargetsInOneSnapshotAcrossConcurrentEdit() {
        var tx = jpa.manager;
        var products = products();
        Instant start = Instant.now().plusSeconds(3600), end = start.plusSeconds(3600);
        var coupon =
                new CouponCreationService(
                                jpa.entities, products, tx, mock(CouponDisplayEventPublisher.class))
                        .create("seller", "old", 100, 1, start, end, end, List.of(1L));

        var selected = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var reader =
                mock(EntityManager.class, org.mockito.AdditionalAnswers.delegatesTo(jpa.entities));
        var type = CouponOffer.class;
        doAnswer(
                        call -> {
                            var offer = jpa.entities.find(type, coupon.id(), LockModeType.NONE);
                            selected.countDown();
                            if (!resume.await(10, TimeUnit.SECONDS))
                                throw new IllegalStateException("조회 작업이 재개되지 않았습니다.");
                            return offer;
                        })
                .when(reader)
                .find(type, coupon.id(), LockModeType.NONE);
        var read =
                new CouponManagementService(
                        reader, products, tx, mock(CouponDisplayEventPublisher.class));
        var write =
                new CouponManagementService(
                        jpa.entities, products, tx, mock(CouponDisplayEventPublisher.class));
        try (var executor = Executors.newSingleThreadExecutor()) {
            var result = executor.submit(() -> read.get("seller", coupon.id()));
            try {
                assertThat(selected.await(10, TimeUnit.SECONDS)).isTrue();
                write.update("seller", coupon.id(), 0, "new", 200, 2, start, end, end, List.of(2L));
                resume.countDown();
                var snapshot = result.get(10, TimeUnit.SECONDS);
                assertThat(snapshot.name()).isEqualTo("old");
                assertThat(snapshot.version()).isZero();
                assertThat(snapshot.productIds()).containsExactly(1L);
                assertThat(write.get("seller", coupon.id()).productIds()).containsExactly(2L);
            } catch (Exception error) {
                throw new AssertionError(error);
            } finally {
                resume.countDown();
            }
        }
    }

    @DisplayName("PostgreSQL에서 같은 버전으로 동시에 수정하면 한 요청만 성공한다")
    @Test
    void concurrentVersionsHaveOneWinnerOnPostgres() {
        var tx = jpa.manager;
        var products = products();
        Instant start = Instant.now().plusSeconds(3600), end = start.plusSeconds(3600);
        var coupon =
                new CouponCreationService(
                                jpa.entities, products, tx, mock(CouponDisplayEventPublisher.class))
                        .create("seller", "old", 100, 1, start, end, end, List.of(1L));
        var service =
                new CouponManagementService(
                        jpa.entities, products, tx, mock(CouponDisplayEventPublisher.class));
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var results =
                    List.of("first", "second").stream()
                            .map(
                                    name ->
                                            executor.submit(
                                                    () -> {
                                                        ready.countDown();
                                                        go.await();
                                                        try {
                                                            service.update(
                                                                    "seller",
                                                                    coupon.id(),
                                                                    0,
                                                                    name,
                                                                    100,
                                                                    1,
                                                                    start,
                                                                    end,
                                                                    end,
                                                                    List.of(1L));
                                                            return true;
                                                        } catch (BusinessException error) {
                                                            assertThat(error.errorCode())
                                                                    .isEqualTo(ErrorCode.CONFLICT);
                                                            return false;
                                                        }
                                                    }))
                            .toList();
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                go.countDown();
                assertThat(results.get(0).get(10, TimeUnit.SECONDS))
                        .isNotEqualTo(results.get(1).get(10, TimeUnit.SECONDS));
            } catch (Exception error) {
                throw new AssertionError(error);
            } finally {
                go.countDown();
            }
        }
        assertThat(service.get("seller", coupon.id()).version()).isEqualTo(1);
    }
}
