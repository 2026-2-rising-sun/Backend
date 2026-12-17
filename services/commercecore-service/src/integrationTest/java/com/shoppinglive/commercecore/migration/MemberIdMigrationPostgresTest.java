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
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("postgres")
@Tag("migration")
class MemberIdMigrationPostgresTest {
    private static final String URL = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
    private static final String USER = System.getenv("COMMERCECORE_TEST_POSTGRES_USER");
    private static final String PASSWORD = System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD");
    private static final String BUYER = "a1b2c3d4-1234-4567-89ab-123456789abc";
    private final String schema = "member_id_test_" + UUID.randomUUID().toString().replace("-", "");
    private Connection connection;
    private JdbcTemplate jdbc;

    @BeforeEach
    void createPreviousSchema() throws SQLException {
        migrateTo("2026121305");
        connection = DriverManager.getConnection(URL, USER, PASSWORD);
        connection.setSchema(schema);
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        jdbc.update(
                "INSERT INTO cart_item(member_id, sku_id, quantity, created_at, updated_at) VALUES (?, 1, 2, now(), now())",
                BUYER.toUpperCase(Locale.ROOT));
    }

    @AfterEach
    void removeTestSchema() throws SQLException {
        try (var db = connection;
                var statement = db.createStatement()) {
            statement.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    private void migrateTo(String version) {
        Flyway.configure()
                .dataSource(URL, USER, PASSWORD)
                .schemas(schema)
                .target(version)
                .load()
                .migrate();
    }

    @Test
    @DisplayName("네 테이블의 기존 대문자 UUID를 소문자로 보존하고 이후 비표준 저장을 거절한다")
    void normalizesMemberIdsInAllFourTables() {
        String uppercase = BUYER.toUpperCase(Locale.ROOT);
        jdbc.update(
                """
            INSERT INTO orders(order_number, member_id, request_key, is_cart_order, status, total_amount,
                discount_amount, expires_at, created_at, updated_at)
            VALUES ('ord', ?, 'key', false, 'PAID', 2000, 0, now(), now(), now())
            """,
                uppercase);
        insertCoupon("coupon", uppercase);
        jdbc.update(
                "INSERT INTO refund_request(member_id, idempotency_key, request_fingerprint, status, created_at, updated_at) VALUES (?, 'refund', 'fingerprint', 'PENDING', now(), now())",
                uppercase);

        migrateTo("2026121306");

        for (String table : List.of("cart_item", "orders", "member_coupon", "refund_request")) {
            assertThat(jdbc.queryForList("select member_id from " + table, String.class))
                    .containsExactly(BUYER);
            assertThatThrownBy(
                            () -> jdbc.update("update " + table + " set member_id = ?", uppercase))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"member", "A1B2C3D4-1234-4567-89AB-123456789ABC"})
    @DisplayName("식별할 수 없는 회원이나 정규화 후 중복되는 쿠폰이 있으면 기존 이력을 모두 보존한다")
    void rollsBackForUnidentifiableOrConflictingOwners(String legacyBuyer) {
        insertCoupon("existing", BUYER);
        insertCoupon("legacy", legacyBuyer);

        assertThatThrownBy(() -> migrateTo("2026121306"))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        error ->
                                assertThat(error.getSQLState())
                                        .isEqualTo(
                                                legacyBuyer.equals("member") ? "23514" : "23505"));
        assertThat(
                        jdbc.queryForList(
                                "select member_id from member_coupon order by id", String.class))
                .containsExactly(BUYER, legacyBuyer);
        assertThat(jdbc.queryForObject("select member_id from cart_item", String.class))
                .isEqualTo(BUYER.toUpperCase(Locale.ROOT));
    }

    @Test
    @DisplayName("장바구니 복합 키 전환은 기존 SKU와 수량 및 생성·수정 시각을 보존한다")
    void preservesCartItemsWhenReplacingPrimaryKey() {
        migrateTo("2026121306");
        var before =
                jdbc.queryForMap(
                        "select member_id, sku_id, quantity, created_at, updated_at from cart_item");
        migrateTo("2026121307");

        assertThat(jdbc.queryForMap("select * from cart_item")).isEqualTo(before);
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "insert into cart_item values (?, 1, 3, now(), now())",
                                        BUYER))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private void insertCoupon(String id, String memberId) {
        jdbc.update(
                "INSERT INTO member_coupon(id, coupon_id, member_id, status, created_at, updated_at) VALUES (?, 'definition', ?, 'USED', now(), now())",
                id,
                memberId);
    }
}
