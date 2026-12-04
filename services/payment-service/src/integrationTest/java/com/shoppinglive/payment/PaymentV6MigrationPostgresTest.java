package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Tag("postgres")
@Tag("migration")
@EnabledIfEnvironmentVariable(named = "PAYMENT_TEST_POSTGRES_URL", matches = ".+")
class PaymentV6MigrationPostgresTest {
    @Test
    @DisplayName("[PAY-DATA-04][LED-06] V5 기존 원장 백필과 PG별 결제 키·보관금 제약을 적용한다")
    void upgradesExistingData() {
        String url = System.getenv("PAYMENT_TEST_POSTGRES_URL");
        String user = System.getenv("PAYMENT_TEST_POSTGRES_USER");
        String password = System.getenv("PAYMENT_TEST_POSTGRES_PASSWORD");
        String schema = "payment_v6_" + UUID.randomUUID().toString().replace("-", "");
        var source = new DriverManagerDataSource(url, user, password);
        Flyway v5 =
                Flyway.configure()
                        .dataSource(source)
                        .locations("classpath:db/payment-migration")
                        .schemas(schema)
                        .defaultSchema(schema)
                        .target("5")
                        .cleanDisabled(false)
                        .load();
        // V6까지만 올려 V6 업그레이드를 본다. 이후 버전(V7 차단 플래그 등)은 이 검사와 무관하다
        Flyway latest =
                Flyway.configure()
                        .dataSource(source)
                        .locations("classpath:db/payment-migration")
                        .schemas(schema)
                        .defaultSchema(schema)
                        .target("6")
                        .cleanDisabled(false)
                        .load();
        try {
            v5.migrate();
            JdbcTemplate jdbc =
                    new JdbcTemplate(
                            new DriverManagerDataSource(
                                    url
                                            + (url.contains("?") ? "&" : "?")
                                            + "currentSchema="
                                            + schema,
                                    user,
                                    password));
            String insert =
                    "INSERT INTO payment(order_ref,buyer_id,amount,status,expires_at,pg_provider,pg_payment_key,created_at,updated_at) VALUES (?, 'buyer', 100, 'APPROVED', now(), ?, ?, now(), now())";
            jdbc.update(insert, "order-1", "TOSS", "same-key");
            Long id =
                    jdbc.queryForObject(
                            "SELECT id FROM payment WHERE order_ref='order-1'", Long.class);
            Long journal =
                    jdbc.queryForObject(
                            "INSERT INTO ledger_journal(ref_type,ref_id,created_at) VALUES ('PAYMENT_APPROVED',?,now()) RETURNING id",
                            Long.class,
                            id.toString());
            jdbc.update(
                    "INSERT INTO ledger_entry(journal_id,account,debit,credit) VALUES (?, 'PG_CUSTODY',100,0), (?, 'BUYER_DEPOSIT',0,100)",
                    journal,
                    journal);
            Long refundId =
                    jdbc.queryForObject(
                            "INSERT INTO refund(refund_request_id, execution_id, payment_id, purpose, amount, request_payload, status, created_at, updated_at) VALUES ('refund-1', ?, ?, 'USER_REFUND', 100, '{}', 'SUCCEEDED', now(), now()) RETURNING id",
                            Long.class,
                            UUID.randomUUID(),
                            id);
            Long refundJournal =
                    jdbc.queryForObject(
                            "INSERT INTO ledger_journal(ref_type,ref_id,created_at) VALUES ('REFUND_SUCCEEDED',?,now()) RETURNING id",
                            Long.class,
                            refundId.toString());
            jdbc.update(
                    "INSERT INTO ledger_entry(journal_id,account,debit,credit) VALUES (?, 'PG_CUSTODY',0,100), (?, 'BUYER_DEPOSIT',100,0)",
                    refundJournal,
                    refundJournal);
            latest.migrate();
            assertThat(latest.info().current().getVersion().getVersion()).isEqualTo("6");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT pg_provider FROM ledger_entry WHERE journal_id=? AND account='PG_CUSTODY'",
                                    String.class,
                                    journal))
                    .isEqualTo("TOSS");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT pg_provider FROM ledger_entry WHERE journal_id=? AND account='BUYER_DEPOSIT'",
                                    String.class,
                                    journal))
                    .isNull();
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT pg_provider FROM ledger_entry WHERE journal_id=? AND account='PG_CUSTODY'",
                                    String.class,
                                    refundJournal))
                    .isEqualTo("TOSS");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT pg_provider FROM ledger_entry WHERE journal_id=? AND account='BUYER_DEPOSIT'",
                                    String.class,
                                    refundJournal))
                    .isNull();
            jdbc.update(insert, "order-2", "MOCK_2", "same-key");
            assertThatThrownBy(() -> jdbc.update(insert, "order-3", "TOSS", "same-key"))
                    .rootCause()
                    .isInstanceOf(java.sql.SQLException.class)
                    .satisfies(
                            e -> {
                                assertThat(((java.sql.SQLException) e).getSQLState())
                                        .isEqualTo("23505");
                                assertThat(e.getMessage()).contains("uq_payment_pg_provider_key");
                            });
            assertThatThrownBy(
                            () ->
                                    jdbc.update(
                                            "INSERT INTO ledger_entry(journal_id,account,debit,credit,pg_provider) VALUES (?, 'PG_CUSTODY',1,0,NULL)",
                                            journal))
                    .rootCause()
                    .isInstanceOf(java.sql.SQLException.class)
                    .satisfies(
                            e -> {
                                assertThat(((java.sql.SQLException) e).getSQLState())
                                        .isEqualTo("23514");
                                assertThat(e.getMessage()).contains("ck_ledger_pg_provider");
                            });
        } finally {
            latest.clean();
        }
    }
}
