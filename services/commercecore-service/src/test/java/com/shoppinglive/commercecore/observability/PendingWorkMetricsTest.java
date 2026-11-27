package com.shoppinglive.commercecore.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.commercecore.support.JpaFixture;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.boot.jdbc.DataSourceBuilder;

class PendingWorkMetricsTest {
    @Test
    @DisplayName("일반 Outbox의 대기량에서 CDC 전용 토픽과 발행 완료 행을 제외한다")
    void excludesCdcAndPublishedMessages() {
        var source =
                DataSourceBuilder.create()
                        .type(com.zaxxer.hikari.HikariDataSource.class)
                        .url("jdbc:h2:mem:metrics_" + UUID.randomUUID() + ";MODE=PostgreSQL")
                        .username("sa")
                        .password("")
                        .build();
        var meters = new SimpleMeterRegistry();
        try (source;
                var jpa =
                        new JpaFixture(
                                source,
                                "com.shoppinglive.common.outbox",
                                "com.shoppinglive.commercecore.payment.entity");
                var metrics = new PendingWorkMetrics(jpa.entities, List.of("cdc"), meters)) {
            jpa.execute(
                    "create table refund_request(status varchar(32), created_at timestamp with time zone)");
            jpa.execute(
                    "create table event_outbox(topic varchar(64), created_at timestamp with time zone, published_at timestamp with time zone)");
            jpa.execute(
                    "insert into event_outbox values ('relay',current_timestamp - interval '1' minute,null),('cdc',current_timestamp - interval '1' day,null),('relay',current_timestamp,current_timestamp)");
            metrics.sample();
            assertThat(
                            meters.get("shoppinglive.pending.count")
                                    .tag("kind", "outbox")
                                    .gauge()
                                    .value())
                    .isEqualTo(1);
            assertThat(
                            meters.get("shoppinglive.pending.count")
                                    .tag("kind", "refund")
                                    .gauge()
                                    .value())
                    .isZero();
            assertThat(
                            meters.get("shoppinglive.pending.oldest.seconds")
                                    .tag("kind", "outbox")
                                    .gauge()
                                    .value())
                    .isBetween(60d, 86_399d);
            assertThat(
                            meters.get("shoppinglive.pending.oldest.seconds")
                                    .tag("kind", "refund")
                                    .gauge()
                                    .value())
                    .isZero();
            jpa.execute("drop table refund_request");
            metrics.sample();
            assertThat(
                            meters.get("shoppinglive.pending.count")
                                    .tag("kind", "outbox")
                                    .gauge()
                                    .value())
                    .isNaN();
            assertThat(meters.get("shoppinglive.pending.query.failures").counter().count())
                    .isEqualTo(1);
        }
    }
}
