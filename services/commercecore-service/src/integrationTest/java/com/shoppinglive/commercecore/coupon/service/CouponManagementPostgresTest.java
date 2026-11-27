package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.shoppinglive.commercecore.product.dto.ProductSnapshot;
import com.shoppinglive.commercecore.product.service.ProductLookup;
import com.shoppinglive.common.core.BusinessException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Tag("postgres")
@EnabledIfEnvironmentVariable(named = "COMMERCECORE_TEST_POSTGRES_URL", matches = ".+")
class CouponManagementPostgresTest {
    @org.junit.jupiter.api.AutoClose private com.shoppinglive.commercecore.support.JpaFixture jpa;

    private void verify(java.util.function.Consumer<DataSource> test) {
        String schema = "coupon_management_" + UUID.randomUUID().toString().replace("-", "");
        String url = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
        var ds =
                new DriverManagerDataSource(
                        url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema,
                        System.getenv().getOrDefault("COMMERCECORE_TEST_POSTGRES_USER", "postgres"),
                        System.getenv()
                                .getOrDefault("COMMERCECORE_TEST_POSTGRES_PASSWORD", "postgres"));
        var flyway =
                Flyway.configure()
                        .dataSource(ds)
                        .schemas(schema)
                        .defaultSchema(schema)
                        .cleanDisabled(false)
                        .load();
        try {
            flyway.migrate();
            jpa =
                    new com.shoppinglive.commercecore.support.JpaFixture(
                            ds, "com.shoppinglive.commercecore.coupon.entity");
            test.accept(ds);
        } finally {
            flyway.clean();
        }
    }

    private ProductLookup products() {
        return id ->
                List.of(1L, 2L).contains(id)
                        ? Optional.of(new ProductSnapshot(id, "상품", null, "seller"))
                        : Optional.empty();
    }

    @DisplayName("동시에 수정되어도 쿠폰 상세의 정의와 대상 상품은 같은 스냅샷을 유지한다")
    @Test
    void detailKeepsDefinitionAndTargetsInOneSnapshotAcrossConcurrentEdit() {
        verify(
                ds -> {
                    var tx = jpa.manager;
                    var products = products();
                    Instant start = Instant.now().plusSeconds(3600), end = start.plusSeconds(3600);
                    var coupon =
                            new CouponCreationService(
                                            jpa.entities,
                                            products,
                                            tx,
                                            org.mockito.Mockito.mock(
                                                    com.shoppinglive.commercecore.coupon.event
                                                            .CouponDisplayEventPublisher.class))
                                    .create("seller", "old", 100, 1, start, end, end, List.of(1L));

                    var selected = new CountDownLatch(1);
                    var resume = new CountDownLatch(1);
                    var reader =
                            mock(
                                    jakarta.persistence.EntityManager.class,
                                    org.mockito.AdditionalAnswers.delegatesTo(jpa.entities));
                    var type = com.shoppinglive.commercecore.coupon.entity.CouponOffer.class;
                    doAnswer(
                                    call -> {
                                        var offer =
                                                jpa.entities.find(
                                                        type,
                                                        coupon.id(),
                                                        jakarta.persistence.LockModeType.NONE);
                                        selected.countDown();
                                        if (!resume.await(10, TimeUnit.SECONDS))
                                            throw new IllegalStateException("조회 작업이 재개되지 않았습니다.");
                                        return offer;
                                    })
                            .when(reader)
                            .find(type, coupon.id(), jakarta.persistence.LockModeType.NONE);
                    var read =
                            new CouponManagementService(
                                    reader,
                                    products,
                                    tx,
                                    org.mockito.Mockito.mock(
                                            com.shoppinglive.commercecore.coupon.event
                                                    .CouponDisplayEventPublisher.class));
                    var write =
                            new CouponManagementService(
                                    jpa.entities,
                                    products,
                                    tx,
                                    org.mockito.Mockito.mock(
                                            com.shoppinglive.commercecore.coupon.event
                                                    .CouponDisplayEventPublisher.class));
                    try (var executor = Executors.newSingleThreadExecutor()) {
                        var result =
                                executor.submit(
                                        () -> {
                                            return read.get("seller", coupon.id());
                                        });
                        try {
                            assertThat(selected.await(10, TimeUnit.SECONDS)).isTrue();
                            write.update(
                                    "seller",
                                    coupon.id(),
                                    0,
                                    "new",
                                    200,
                                    2,
                                    start,
                                    end,
                                    end,
                                    List.of(2L));
                            resume.countDown();
                            var snapshot = result.get(10, TimeUnit.SECONDS);
                            assertThat(snapshot.name()).isEqualTo("old");
                            assertThat(snapshot.version()).isZero();
                            assertThat(snapshot.productIds()).containsExactly(1L);
                            assertThat(write.get("seller", coupon.id()).productIds())
                                    .containsExactly(2L);
                        } catch (Exception error) {
                            throw new AssertionError(error);
                        } finally {
                            resume.countDown();
                        }
                    }
                });
    }

    @DisplayName("PostgreSQL에서 같은 버전으로 동시에 수정하면 한 요청만 성공한다")
    @Test
    void concurrentVersionsHaveOneWinnerOnPostgres() {
        verify(
                ds -> {
                    var tx = jpa.manager;
                    var products = products();
                    Instant start = Instant.now().plusSeconds(3600), end = start.plusSeconds(3600);
                    var coupon =
                            new CouponCreationService(
                                            jpa.entities,
                                            products,
                                            tx,
                                            org.mockito.Mockito.mock(
                                                    com.shoppinglive.commercecore.coupon.event
                                                            .CouponDisplayEventPublisher.class))
                                    .create("seller", "old", 100, 1, start, end, end, List.of(1L));
                    var service =
                            new CouponManagementService(
                                    jpa.entities,
                                    products,
                                    tx,
                                    org.mockito.Mockito.mock(
                                            com.shoppinglive.commercecore.coupon.event
                                                    .CouponDisplayEventPublisher.class));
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
                                                                    } catch (
                                                                            BusinessException
                                                                                    error) {
                                                                        assertThat(
                                                                                        error
                                                                                                .errorCode())
                                                                                .isEqualTo(
                                                                                        com
                                                                                                .shoppinglive
                                                                                                .common
                                                                                                .core
                                                                                                .ErrorCode
                                                                                                .CONFLICT);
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
                });
    }
}
