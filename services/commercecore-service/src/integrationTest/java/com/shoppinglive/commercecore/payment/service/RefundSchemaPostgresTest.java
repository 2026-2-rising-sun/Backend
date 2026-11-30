package com.shoppinglive.commercecore.payment.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.commercecore.support.PostgresTestUrl;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Tag("postgres")
@Tag("migration")
@EnabledIfEnvironmentVariable(named = "COMMERCECORE_TEST_POSTGRES_URL", matches = ".+")
class RefundSchemaPostgresTest {

    private void verify(Consumer<JdbcTemplate> test) {
        String schema = "refund_schema_" + UUID.randomUUID().toString().replace("-", "");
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
            test.accept(new JdbcTemplate(dataSource));
        } finally {
            flyway.clean();
        }
    }

    @DisplayName("환불 테이블은 요청·주문별 금액과 판매자 소유권 스냅샷을 유지한다")
    @Test
    void refundTablesKeepRequestAndOrderLevelAmountsAndSellerOwnershipSnapshot() {
        verify(
                jdbc -> {
                    assertThat(columns(jdbc, "refund_request"))
                            .contains(
                                    "payment_group_id",
                                    "member_id",
                                    "idempotency_key",
                                    "request_fingerprint",
                                    "refund_amount",
                                    "status",
                                    "requested_at",
                                    "resolved_at");
                    assertThat(columns(jdbc, "refund_target_order"))
                            .contains(
                                    "refund_request_id",
                                    "order_id",
                                    "product_id_snapshot",
                                    "seller_id_snapshot",
                                    "refund_amount");
                    assertThat(indexes(jdbc, "refund_target_order"))
                            .contains("ix_refund_target_order", "ix_refund_target_seller_request");
                });
    }

    @DisplayName("환불 금액은 0을 허용하고 상태 제약은 환불 생명주기를 포함한다")
    @Test
    void refundAmountsAllowZeroAndStatusConstraintContainsTheRefundLifecycle() {
        verify(
                jdbc -> {
                    List<String> constraints =
                            jdbc.queryForList(
                                    """
                SELECT pg_get_constraintdef(oid)
                  FROM pg_constraint
                 WHERE conrelid = 'refund_request'::regclass
                """,
                                    String.class);

                    assertThat(constraints)
                            .anySatisfy(value -> assertThat(value).contains("refund_amount >= 0"));
                    assertThat(constraints)
                            .anySatisfy(
                                    value ->
                                            assertThat(value)
                                                    .contains(
                                                            "PROCESSING",
                                                            "UNKNOWN",
                                                            "SUCCESS",
                                                            "FAILED"));
                });
    }

    @DisplayName("환불 요청은 멱등 키와 요청 지문을 필수로 요구한다")
    @Test
    void refundRequestsRequireIdempotencyKeyAndFingerprint() {
        verify(
                jdbc -> {
                    List<String> constraints =
                            jdbc.queryForList(
                                    """
                SELECT pg_get_constraintdef(oid)
                  FROM pg_constraint
                 WHERE conrelid = 'refund_request'::regclass
                """,
                                    String.class);
                    assertThat(constraints)
                            .anySatisfy(
                                    value ->
                                            assertThat(value)
                                                    .contains("member_id", "idempotency_key"));
                    assertThat(columns(jdbc, "refund_request")).contains("request_fingerprint");
                });
    }

    @Test
    @DisplayName("신규 Kafka 원문·결과 버전·사용자 이전상태와 시스템 단일 fence 제약을 생성한다")
    void createsKafkaIntentAndCompensationFence() {
        verify(
                jdbc -> {
                    assertThat(columns(jdbc, "core_refund_intent"))
                            .contains(
                                    "refund_request_id",
                                    "purpose",
                                    "request_payload",
                                    "user_request_id",
                                    "execution_id",
                                    "result_version",
                                    "result_payload",
                                    "completed_at");
                    assertThat(columns(jdbc, "core_refund_result_event"))
                            .contains("event_id", "refund_request_id", "payload");
                    assertThat(columns(jdbc, "refund_target_order"))
                            .contains("quantity", "previous_status");
                    assertThat(
                                    jdbc.queryForObject(
                                            "SELECT indexdef FROM pg_indexes WHERE schemaname=current_schema() AND indexname='uk_core_system_compensation'",
                                            String.class))
                            .contains("UNIQUE", "payment_group_id", "SYSTEM_COMPENSATION");
                    for (String table : List.of("orders", "payment_group"))
                        assertThat(
                                        jdbc.queryForList(
                                                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid=?::regclass",
                                                String.class,
                                                table))
                                .anySatisfy(value -> assertThat(value).contains("CANCEL_PENDING"));
                });
    }

    private static List<String> columns(JdbcTemplate jdbc, String table) {
        return jdbc.queryForList(
                """
            SELECT column_name FROM information_schema.columns
             WHERE table_schema = current_schema() AND table_name = ?
            """,
                String.class,
                table);
    }

    private static List<String> indexes(JdbcTemplate jdbc, String table) {
        return jdbc.queryForList(
                """
            SELECT indexname FROM pg_indexes
             WHERE schemaname = current_schema() AND tablename = ?
            """,
                String.class,
                table);
    }
}
