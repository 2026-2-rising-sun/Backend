package com.shoppinglive.commercecore.payment.service;

import static org.assertj.core.api.Assertions.*;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Tag("postgres")
@Tag("migration")
@EnabledIfEnvironmentVariable(named = "COMMERCECORE_TEST_POSTGRES_URL", matches = ".+")
class OrderPaymentRelayPgProviderMigrationPostgresTest {

    @Test
    @DisplayName("[#455] V120은 결제창이 열린 기존 행만 TOSS로 채우고 값 CHECK를 걸며 구 Core 공존을 위해 짝 형태를 허용한다")
    void migratesExistingRelayRowsAndEnforcesPgProviderConstraints() {
        String schema = "relay_pg_provider_" + UUID.randomUUID().toString().replace("-", "");
        var dataSource =
                new DriverManagerDataSource(
                        System.getenv("COMMERCECORE_TEST_POSTGRES_URL")
                                + "?currentSchema="
                                + schema,
                        System.getenv("COMMERCECORE_TEST_POSTGRES_USER"),
                        System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD"));
        var beforeV120 =
                Flyway.configure()
                        .dataSource(dataSource)
                        .schemas(schema)
                        .defaultSchema(schema)
                        .target("119")
                        .load();
        var all =
                Flyway.configure()
                        .dataSource(dataSource)
                        .schemas(schema)
                        .defaultSchema(schema)
                        .cleanDisabled(false)
                        .load();
        try {
            beforeV120.migrate();
            var jdbc = new JdbcTemplate(dataSource);
            assertThat(jdbc.queryForObject("SELECT current_schema()", String.class))
                    .isEqualTo(schema);
            int v119Checksum =
                    jdbc.queryForObject(
                            "SELECT checksum FROM flyway_schema_history WHERE version='119'",
                            Integer.class);

            insertPaymentGroup(jdbc, 1, "ORD-1", "member-1", "PENDING_PAYMENT");
            insertPaymentGroup(jdbc, 2, "ORD-2", "member-2", "PENDING_PAYMENT");
            insertPaymentGroup(jdbc, 3, "ORD-3", "member-3", "PENDING_PAYMENT");
            insertPaymentGroup(jdbc, 4, "ORD-4", "member-4", "PAID");

            jdbc.update(
                    "INSERT INTO order_payment_relay(payment_group_id,remote_payment_id,pg_order_id,payment_status,approved_at) VALUES(1,NULL,NULL,'PREPARING',NULL)");
            jdbc.update(
                    "INSERT INTO order_payment_relay(payment_group_id,remote_payment_id,pg_order_id,payment_status,approved_at) VALUES(2,1001,'ORD-2-1','CREATED',NULL)");
            jdbc.update(
                    "INSERT INTO order_payment_relay(payment_group_id,remote_payment_id,pg_order_id,payment_status,approved_at) VALUES(3,1002,NULL,'DECLINED',NULL)");
            jdbc.update(
                    "INSERT INTO order_payment_relay(payment_group_id,remote_payment_id,pg_order_id,payment_status,approved_at) VALUES(4,1003,'ORD-4-1','APPROVED',now())");

            all.migrate();

            assertThat(
                            jdbc.queryForList(
                                    """
                                    SELECT column_name
                                    FROM information_schema.columns
                                    WHERE table_schema = ?
                                      AND table_name = 'order_payment_relay'
                                      AND column_name = 'pg_provider'
                                    """,
                                    String.class,
                                    schema))
                    .containsExactly("pg_provider");

            assertThat(
                            jdbc.queryForObject(
                                    "SELECT pg_provider FROM order_payment_relay WHERE payment_group_id=1",
                                    String.class))
                    .isNull();
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT pg_provider FROM order_payment_relay WHERE payment_group_id=2",
                                    String.class))
                    .isEqualTo("TOSS");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT pg_provider FROM order_payment_relay WHERE payment_group_id=3",
                                    String.class))
                    .isNull();
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT pg_provider FROM order_payment_relay WHERE payment_group_id=4",
                                    String.class))
                    .isEqualTo("TOSS");

            assertThat(
                            jdbc.queryForObject(
                                    "SELECT checksum FROM flyway_schema_history WHERE version='119'",
                                    Integer.class))
                    .isEqualTo(v119Checksum);

            assertThatThrownBy(
                            () ->
                                    jdbc.update(
                                            "UPDATE order_payment_relay SET pg_provider='KAKAO' WHERE payment_group_id=2"))
                    .isInstanceOf(DataIntegrityViolationException.class);

            // expand 단계: 구 Core 바이너리가 공존하거나 롤백돼도 pg_order_id만 단독으로 쓰거나 비울 수 있어야 한다.
            assertThatCode(
                            () ->
                                    jdbc.update(
                                            "UPDATE order_payment_relay SET pg_order_id=NULL WHERE payment_group_id=2"))
                    .doesNotThrowAnyException();
            assertThatCode(
                            () ->
                                    jdbc.update(
                                            "UPDATE order_payment_relay SET pg_order_id='ORD-1-1' WHERE payment_group_id=1"))
                    .doesNotThrowAnyException();

            jdbc.update(
                    "UPDATE order_payment_relay SET pg_order_id='ORD-2-2', pg_provider='MOCK_2' WHERE payment_group_id=2");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT pg_provider FROM order_payment_relay WHERE payment_group_id=2",
                                    String.class))
                    .isEqualTo("MOCK_2");

            jdbc.update(
                    "UPDATE order_payment_relay SET pg_order_id=NULL, pg_provider=NULL WHERE payment_group_id=2");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT pg_provider FROM order_payment_relay WHERE payment_group_id=2",
                                    String.class))
                    .isNull();
        } finally {
            all.clean();
        }
    }

    private static void insertPaymentGroup(
            JdbcTemplate jdbc, long id, String number, String memberId, String status) {
        jdbc.update(
                "INSERT INTO payment_group(id,group_number,member_id,request_key,fingerprint,total_amount,discount_amount,payable_amount,status,expires_at,policy_version,version,created_at,updated_at) VALUES(?,?,?,?,?,12000,0,12000,?,now(),1,0,now(),now())",
                id,
                number,
                memberId,
                "key-" + id,
                "hash-" + id,
                status);
    }
}
