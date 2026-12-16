package com.shoppinglive.commercecore.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("postgres")
@Tag("migration")
class RefundConnectionMigrationPostgresTest {
    private static final String URL = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
    private static final String USER = System.getenv("COMMERCECORE_TEST_POSTGRES_USER");
    private static final String PASSWORD = System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD");
    private static final String MEMBER = "5c2e8f1a-0000-4000-8000-6d4c0b9e7a13";
    private final String schema =
            "refund_connection_" + UUID.randomUUID().toString().replace("-", "");
    private Connection connection;
    private JdbcTemplate jdbc;

    @BeforeEach
    void createPreviousSchema() throws SQLException {
        migrateTo("2026121309");
        connection = DriverManager.getConnection(URL, USER, PASSWORD);
        connection.setSchema(schema);
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }

    @AfterEach
    void removeTestSchema() throws SQLException {
        try (Connection db = connection;
                Statement statement = db.createStatement()) {
            statement.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @Test
    @DisplayName("결제된 주문에만 결제 확정 시각을 채우고 결과를 모르던 환불은 대기로 합친다")
    void fillsPaidAtAndMergesUnknownRefunds() {
        insertOrder("paid", "PAID");
        insertOrder("waiting", "PENDING");
        for (String status : new String[] {"PENDING", "UNKNOWN", "SUCCEEDED", "FAILED"}) {
            jdbc.update(
                    """
                    INSERT INTO refund_request(member_id, idempotency_key, request_fingerprint, status,
                        created_at, updated_at)
                    VALUES (?, ?, 'fingerprint', ?, now(), now())
                    """,
                    MEMBER,
                    status,
                    status);
        }

        migrateTo("2026121310");

        assertThat(
                        jdbc.queryForObject(
                                "select paid_at = updated_at from orders where order_number='paid'",
                                Boolean.class))
                .isTrue();
        assertThat(
                        jdbc.queryForObject(
                                "select paid_at is null from orders where order_number='waiting'",
                                Boolean.class))
                .isTrue();
        assertThat(jdbc.queryForList("select status from refund_request order by id", String.class))
                .containsExactly("PENDING", "PENDING", "SUCCEEDED", "FAILED");
    }

    private void migrateTo(String version) {
        Flyway.configure()
                .dataSource(URL, USER, PASSWORD)
                .schemas(schema)
                .target(version)
                .load()
                .migrate();
    }

    private void insertOrder(String orderNumber, String status) {
        jdbc.update(
                """
                INSERT INTO orders(order_number, member_id, request_key, is_cart_order, status,
                    total_amount, discount_amount, expires_at, created_at, updated_at)
                VALUES (?, ?, ?, false, ?, 1000, 0, now(), now() - interval '2 hours',
                    now() - interval '1 hour')
                """,
                orderNumber,
                MEMBER,
                orderNumber,
                status);
    }
}
