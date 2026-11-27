package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shoppinglive.commercecore.support.PostgresTestUrl;
import com.shoppinglive.common.core.BusinessException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Tag("postgres")
@EnabledIfEnvironmentVariable(named = "COMMERCECORE_TEST_POSTGRES_URL", matches = ".+")
class CouponPreviewPostgresTest {
    @org.junit.jupiter.api.AutoClose private com.shoppinglive.commercecore.support.JpaFixture jpa;
    private static final String COUPON = "coupon-preview";
    private static final String MEMBER = "member";

    @DisplayName("PostgreSQL에서 본인 유효 쿠폰과 대상 상품을 검증하되 예약하지 않는다")
    @Test
    void validatesOwnedActiveCouponAndTargetAgainstPostgresWithoutReservingIt() {
        String schema = "coupon_preview_" + UUID.randomUUID().toString().replace("-", "");
        String url = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
        var dataSource =
                new DriverManagerDataSource(
                        PostgresTestUrl.withSchema(url, schema),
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
            Instant now = Instant.parse("2026-10-09T12:00:00Z");
            var jdbc = new JdbcTemplate(dataSource);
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
            jdbc.update("INSERT INTO coupon_target(coupon_id,product_id) VALUES (?,?)", COUPON, 1L);
            jdbc.update(
                    "INSERT INTO member_coupon(id,coupon_id,member_id,status,claimed_at) VALUES (?,?,?,'AVAILABLE',?)",
                    UUID.randomUUID().toString(),
                    COUPON,
                    MEMBER,
                    Timestamp.from(now));
            jpa =
                    new com.shoppinglive.commercecore.support.JpaFixture(
                            dataSource, "com.shoppinglive.commercecore.coupon.entity");
            var service = new CouponPreviewService(jpa.entities, Clock.fixed(now, ZoneOffset.UTC));

            var quote =
                    service.preview(
                            MEMBER,
                            COUPON,
                            List.of(
                                    new CouponPreviewService.PricedItem("cart:1", 1, 1000),
                                    new CouponPreviewService.PricedItem("cart:2", 2, 2000)));
            assertThat(quote.discountAmount()).isEqualTo(100);
            assertThat(quote.payableAmount()).isEqualTo(2900);
            assertThat(quote.itemDiscounts())
                    .containsEntry("cart:1", 100L)
                    .containsEntry("cart:2", 0L);
            assertThatThrownBy(
                            () ->
                                    service.preview(
                                            "other-member",
                                            COUPON,
                                            List.of(
                                                    new CouponPreviewService.PricedItem(
                                                            "cart:1", 1, 1000))))
                    .isInstanceOf(BusinessException.class);
            assertThatThrownBy(
                            () ->
                                    service.preview(
                                            MEMBER,
                                            COUPON,
                                            List.of(
                                                    new CouponPreviewService.PricedItem(
                                                            "cart:1", 2, 1000))))
                    .isInstanceOf(BusinessException.class);
            jdbc.update("UPDATE coupon_definition SET fixed_discount=2 WHERE id=?", COUPON);
            jdbc.update("INSERT INTO coupon_target(coupon_id,product_id) VALUES (?,?)", COUPON, 2L);
            jdbc.update("INSERT INTO coupon_target(coupon_id,product_id) VALUES (?,?)", COUPON, 3L);
            var tiedQuote =
                    service.preview(
                            MEMBER,
                            COUPON,
                            List.of(
                                    new CouponPreviewService.PricedItem("cart:309", 3, 1000),
                                    new CouponPreviewService.PricedItem("cart:205", 2, 1000),
                                    new CouponPreviewService.PricedItem("cart:101", 1, 1000)));
            assertThat(tiedQuote.discountAmount()).isEqualTo(2);
            assertThat(tiedQuote.payableAmount()).isEqualTo(2998);
            assertThat(tiedQuote.itemDiscounts())
                    .containsEntry("cart:101", 1L)
                    .containsEntry("cart:205", 1L)
                    .containsEntry("cart:309", 0L);
            jdbc.update("UPDATE coupon_definition SET fixed_discount=1 WHERE id=?", COUPON);
            var numericTieQuote =
                    service.preview(
                            MEMBER,
                            COUPON,
                            List.of(
                                    new CouponPreviewService.PricedItem("cart:10", 2, 1000),
                                    new CouponPreviewService.PricedItem("cart:2", 3, 1000)));
            assertThat(numericTieQuote.itemDiscounts())
                    .containsEntry("cart:2", 1L)
                    .containsEntry("cart:10", 0L);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT status FROM member_coupon WHERE coupon_id=?",
                                    String.class,
                                    COUPON))
                    .isEqualTo("AVAILABLE");
        } finally {
            flyway.clean();
        }
    }
}
