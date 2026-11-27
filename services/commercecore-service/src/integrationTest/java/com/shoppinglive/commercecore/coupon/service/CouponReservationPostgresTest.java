package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shoppinglive.common.core.BusinessException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("postgres")
@EnabledIfEnvironmentVariable(named = "COMMERCECORE_TEST_POSTGRES_URL", matches = ".+")
class CouponReservationPostgresTest {
    @org.junit.jupiter.api.AutoClose private com.shoppinglive.commercecore.support.JpaFixture jpa;
    private static final String COUPON = "coupon-reservation";
    private static final String MEMBER = "member";

    private void verify(java.util.function.Consumer<Context> test) {
        String schema = "coupon_reservation_" + UUID.randomUUID().toString().replace("-", "");
        String url = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
        var dataSource =
                new DriverManagerDataSource(
                        url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema,
                        System.getenv().getOrDefault("COMMERCECORE_TEST_POSTGRES_USER", "postgres"),
                        System.getenv()
                                .getOrDefault("COMMERCECORE_TEST_POSTGRES_PASSWORD", "postgres"));
        var flyway =
                Flyway.configure()
                        .dataSource(dataSource)
                        .schemas(schema)
                        .defaultSchema(schema)
                        .cleanDisabled(false)
                        .load();
        try {
            flyway.migrate();
            var jdbc = new JdbcTemplate(dataSource);
            Instant now = Instant.now();
            jdbc.update(
                    """
                INSERT INTO coupon_definition(id,seller_id,name,fixed_discount,issuance_limit,issued_count,
                    starts_at,ends_at,expires_at,created_at) VALUES (?,?,?,100,2,1,?,?,?,?)
                """,
                    COUPON,
                    "seller",
                    "쿠폰",
                    Timestamp.from(now.minusSeconds(60)),
                    Timestamp.from(now.plusSeconds(3600)),
                    Timestamp.from(now.plusSeconds(7200)),
                    Timestamp.from(now));
            jdbc.update(
                    "INSERT INTO member_coupon(id,coupon_id,member_id,status,claimed_at) VALUES (?,?,?,'AVAILABLE',?)",
                    UUID.randomUUID().toString(),
                    COUPON,
                    MEMBER,
                    Timestamp.from(now));
            jpa =
                    new com.shoppinglive.commercecore.support.JpaFixture(
                            dataSource, "com.shoppinglive.commercecore.coupon.entity");
            test.accept(
                    new Context(
                            jpa.entities, jpa.manager, new CouponReservationService(jpa.entities)));
        } finally {
            flyway.clean();
        }
    }

    @DisplayName("동시 쿠폰 예약은 한 요청만 성공하고 상태 전이를 원자적으로 처리한다")
    @Test
    void oneConcurrentReservationWinsAndTransitionsAreAtomic() {
        verify(
                context -> {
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
                                                                    if (!start.await(
                                                                            5, TimeUnit.SECONDS)) {
                                                                        throw new IllegalStateException(
                                                                                "재고 예약 경쟁이 시작되지 않았습니다.");
                                                                    }
                                                                    try {
                                                                        return new TransactionTemplate(
                                                                                        context
                                                                                                .manager())
                                                                                .execute(
                                                                                        status -> {
                                                                                            context.reservations()
                                                                                                    .reserve(
                                                                                                            MEMBER,
                                                                                                            COUPON);
                                                                                            return true;
                                                                                        });
                                                                    } catch (
                                                                            BusinessException
                                                                                    conflict) {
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
                                                                return future.get(
                                                                        10, TimeUnit.SECONDS);
                                                            } catch (Exception exception) {
                                                                throw new RuntimeException(
                                                                        exception);
                                                            }
                                                        })
                                                .filter(Boolean.TRUE::equals)
                                                .count())
                                .isEqualTo(1);
                    }

                    assertThat(status(context.entities())).isEqualTo("RESERVED");
                    new TransactionTemplate(context.manager())
                            .executeWithoutResult(
                                    status -> context.reservations().release(MEMBER, COUPON));
                    assertThat(status(context.entities())).isEqualTo("AVAILABLE");
                    new TransactionTemplate(context.manager())
                            .executeWithoutResult(
                                    status -> context.reservations().reserve(MEMBER, COUPON));
                    new TransactionTemplate(context.manager())
                            .executeWithoutResult(
                                    status ->
                                            context.reservations()
                                                    .confirmForOrder(MEMBER, COUPON, 42L));
                    assertThat(status(context.entities())).isEqualTo("USED");
                    assertThatThrownBy(
                                    () ->
                                            new TransactionTemplate(context.manager())
                                                    .executeWithoutResult(
                                                            status ->
                                                                    context.reservations()
                                                                            .reserve(
                                                                                    MEMBER,
                                                                                    COUPON)))
                            .isInstanceOf(BusinessException.class);
                });
    }

    @DisplayName("호출 트랜잭션이 롤백되면 쿠폰 예약도 롤백한다")
    @Test
    void reservationRollsBackWithItsCallerTransaction() {
        verify(
                context -> {
                    new TransactionTemplate(context.manager())
                            .executeWithoutResult(
                                    status -> {
                                        context.reservations().reserve(MEMBER, COUPON);
                                        status.setRollbackOnly();
                                    });
                    assertThat(status(context.entities())).isEqualTo("AVAILABLE");
                });
    }

    @DisplayName("행사 종료 후에도 수령한 쿠폰은 예약할 수 있지만 쿠폰 만료 후에는 거절한다")
    @Test
    void claimedCouponCanBeReservedAfterEventEndsButNotAfterCouponExpiry() {
        verify(
                context -> {
                    Instant now = Instant.now();
                    new TransactionTemplate(context.manager())
                            .executeWithoutResult(
                                    tx ->
                                            context.entities()
                                                    .createQuery(
                                                            "update CouponOffer set endsAt=:end,expiresAt=:expiry where id=:id")
                                                    .setParameter("end", now.minusSeconds(60))
                                                    .setParameter("expiry", now.plusSeconds(3600))
                                                    .setParameter("id", COUPON)
                                                    .executeUpdate());

                    new TransactionTemplate(context.manager())
                            .executeWithoutResult(
                                    status -> context.reservations().reserve(MEMBER, COUPON));
                    assertThat(status(context.entities())).isEqualTo("RESERVED");

                    new TransactionTemplate(context.manager())
                            .executeWithoutResult(
                                    status -> context.reservations().release(MEMBER, COUPON));
                    new TransactionTemplate(context.manager())
                            .executeWithoutResult(
                                    tx ->
                                            context.entities()
                                                    .createQuery(
                                                            "update CouponOffer set expiresAt=:expiry where id=:id")
                                                    .setParameter("expiry", now.minusSeconds(1))
                                                    .setParameter("id", COUPON)
                                                    .executeUpdate());
                    assertThatThrownBy(
                                    () ->
                                            new TransactionTemplate(context.manager())
                                                    .executeWithoutResult(
                                                            status ->
                                                                    context.reservations()
                                                                            .reserve(
                                                                                    MEMBER,
                                                                                    COUPON)))
                            .isInstanceOf(BusinessException.class);
                });
    }

    private static String status(jakarta.persistence.EntityManager entities) {
        return entities.createQuery(
                        "select c.status from IssuedCoupon c where c.memberId=:member and c.couponId=:coupon",
                        String.class)
                .setParameter("member", MEMBER)
                .setParameter("coupon", COUPON)
                .getSingleResult();
    }

    private record Context(
            jakarta.persistence.EntityManager entities,
            org.springframework.transaction.PlatformTransactionManager manager,
            CouponReservationService reservations) {}
}
