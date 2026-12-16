package com.shoppinglive.commercecore.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("postgres")
@Tag("migration")
class SellerIdMigrationPostgresTest {
    private static final String URL = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
    private static final String USER = System.getenv("COMMERCECORE_TEST_POSTGRES_USER");
    private static final String PASSWORD = System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD");
    private static final String SELLER = "a1b2c3d4-1234-4567-89ab-123456789abc";
    private final String schema = "seller_id_test_" + UUID.randomUUID().toString().replace("-", "");
    private Connection connection;
    private JdbcTemplate jdbc;

    @BeforeEach
    void createPreviousSchema() throws SQLException {
        migrateTo("2026121307");
        connection = DriverManager.getConnection(URL, USER, PASSWORD);
        connection.setSchema(schema);
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }

    @AfterEach
    void removeTestSchema() throws SQLException {
        try (var db = connection;
                var statement = db.createStatement()) {
            statement.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @Test
    @DisplayName("SKU와 쿠폰의 대문자 판매자 UUID를 소문자로 보존하고 이후 UUID가 아닌 저장을 거절한다")
    void normalizesSellerIds() {
        insertSku(1, SELLER.toUpperCase(Locale.ROOT));
        jdbc.update(
                """
                INSERT INTO coupon_definition(coupon_id, seller_id, name, fixed_discount, issuance_limit,
                    issued_count, starts_at, ends_at, expires_at, created_at, updated_at)
                VALUES ('coupon', ?, '할인', 1000, 10, 0, now(), now() + interval '1 day',
                    now() + interval '2 days', now(), now())
                """,
                SELLER.toUpperCase(Locale.ROOT));

        migrateTo("2026121308");

        for (String table : List.of("sku", "coupon_definition")) {
            assertThat(jdbc.queryForObject("select seller_id from " + table, String.class))
                    .isEqualTo(SELLER);
            assertThatThrownBy(() -> jdbc.update("update " + table + " set seller_id = 'seller'"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    @DisplayName("UUID가 아닌 판매자 ID가 있으면 전환을 중단하고 기존 값을 모두 보존한다")
    void rollsBackForUnidentifiableSeller() {
        insertSku(1, SELLER.toUpperCase(Locale.ROOT));
        insertSku(2, "Seller-A");

        assertThatThrownBy(() -> migrateTo("2026121308"))
                .rootCause()
                .isInstanceOf(SQLException.class);

        assertThat(jdbc.queryForList("select seller_id from sku order by sku_id", String.class))
                .containsExactly(SELLER.toUpperCase(Locale.ROOT), "Seller-A");
    }

    private void migrateTo(String version) {
        Flyway.configure()
                .dataSource(URL, USER, PASSWORD)
                .schemas(schema)
                .target(version)
                .load()
                .migrate();
    }

    private void insertSku(long skuId, String sellerId) {
        jdbc.update(
                """
                INSERT INTO sku(sku_id, product_id, seller_id, price, available, reserved, is_sale_ended,
                    created_at, updated_at)
                VALUES (?, 1, ?, 1000, 0, 0, false, now(), now())
                """,
                skuId,
                sellerId);
    }
}
