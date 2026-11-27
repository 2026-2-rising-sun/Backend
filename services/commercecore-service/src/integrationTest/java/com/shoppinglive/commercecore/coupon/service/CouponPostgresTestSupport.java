package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.support.JpaFixture;
import com.shoppinglive.commercecore.support.PostgresTestUrl;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@Tag("postgres")
@EnabledIfEnvironmentVariable(named = "COMMERCECORE_TEST_POSTGRES_URL", matches = ".+")
abstract class CouponPostgresTestSupport {
    private Flyway flyway;
    JpaFixture jpa;

    @BeforeEach
    void migrateCouponSchema() {
        String schema = "coupon_test_" + UUID.randomUUID().toString().replace("-", "");
        String url = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
        String schemaUrl = PostgresTestUrl.withSchema(url, schema);
        flyway =
                Flyway.configure()
                        .dataSource(
                                schemaUrl,
                                System.getenv()
                                        .getOrDefault(
                                                "COMMERCECORE_TEST_POSTGRES_USER", "postgres"),
                                System.getenv()
                                        .getOrDefault(
                                                "COMMERCECORE_TEST_POSTGRES_PASSWORD", "postgres"))
                        .schemas(schema)
                        .defaultSchema(schema)
                        .cleanDisabled(false)
                        .load();
        flyway.migrate();
        jpa =
                new JpaFixture(
                        flyway.getConfiguration().getDataSource(),
                        "com.shoppinglive.commercecore.coupon.entity");
    }

    @AfterEach
    void cleanCouponSchema() {
        try {
            if (jpa != null) jpa.close();
        } finally {
            if (flyway != null) flyway.clean();
        }
    }
}
