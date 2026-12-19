package com.shoppinglive.commercecore.coupon.claim;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.shoppinglive.commercecore.client.catalog.CatalogClient;
import com.shoppinglive.commercecore.coupon.dto.RegisterCouponRequest;
import com.shoppinglive.commercecore.coupon.service.CouponRegistrationService;
import com.shoppinglive.commercecore.security.MemberSecuritySupport;
import com.shoppinglive.commercecore.sku.service.SkuService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 쿠폰 발급 접수 통합 테스트의 공통 준비. 격리 PostgreSQL에 클래스마다 스키마를 따로 만들고 EmbeddedKafka를 쓴다. */
abstract class CouponClaimKafkaSupport extends MemberSecuritySupport {
    static final String TOPIC = "commercecore.coupon-claim.requests.v1";
    static final String DLT = TOPIC + ".dlt";
    static final String URL = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
    static final String USER = System.getenv("COMMERCECORE_TEST_POSTGRES_USER");
    static final String PASSWORD = System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD");
    static final Duration PROCESSING_TIMEOUT = Duration.ofSeconds(30);
    private static final AtomicLong SKU_IDS = new AtomicLong(5000);

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired MeterRegistry meterRegistry;
    @Autowired EmbeddedKafkaBroker broker;
    @Autowired SkuService skuService;
    @Autowired CouponRegistrationService couponRegistrationService;
    @MockitoBean CatalogClient catalogClient;

    final UUID sellerId = UUID.randomUUID();

    static void database(DynamicPropertyRegistry properties, String schema) {
        properties.add("spring.datasource.url", () -> URL);
        properties.add("spring.datasource.username", () -> USER);
        properties.add("spring.datasource.password", () -> PASSWORD);
        properties.add("spring.datasource.hikari.schema", () -> schema);
        properties.add("spring.flyway.schemas", () -> schema);
        properties.add("spring.flyway.default-schema", () -> schema);
    }

    static void dropSchema(String schema) throws Exception {
        try (Connection connection = DriverManager.getConnection(URL, USER, PASSWORD);
                Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    /** 지금 발급 중인 쿠폰을 만든다. */
    String registerOpenCoupon(int issuanceLimit) {
        long skuId = SKU_IDS.incrementAndGet();
        skuService.registerSku(skuId, 8, sellerId, 1000, 5);
        Instant now = Instant.now();
        return couponRegistrationService.registerCoupon(
                sellerId,
                new RegisterCouponRequest(
                        "선착순 쿠폰",
                        500,
                        issuanceLimit,
                        now.minusSeconds(60),
                        now.plusSeconds(3600),
                        now.plusSeconds(7200),
                        List.of(skuId)));
    }

    ResultActions claim(UUID memberId, String couponId) throws Exception {
        return mvc.perform(
                post("/v1/coupons/{id}/claims", couponId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(memberId.toString(), "USER")));
    }

    int memberCoupons(String couponId, UUID memberId) {
        return jdbc.queryForObject(
                "select count(*) from member_coupon where coupon_id = ? and member_id = ?",
                Integer.class,
                couponId,
                memberId.toString());
    }

    int memberCoupons(String couponId) {
        return jdbc.queryForObject(
                "select count(*) from member_coupon where coupon_id = ?", Integer.class, couponId);
    }

    int issuedCount(String couponId) {
        return jdbc.queryForObject(
                "select issued_count from coupon_definition where coupon_id = ?",
                Integer.class,
                couponId);
    }

    int issuedEvents(String couponId) {
        return jdbc.queryForObject(
                "select count(*) from event_outbox where topic = 'commerce.coupon-info.v1'"
                        + " and message_key = ? and event_type = 'CouponIssued'",
                Integer.class,
                couponId);
    }

    double accepted(String couponId) {
        return count(
                meterRegistry
                        .find(CouponClaimMetrics.ACCEPTED)
                        .tags("couponId", couponId, "mode", "kafka")
                        .counter());
    }

    double rejected(String couponId, String reason) {
        return count(
                meterRegistry
                        .find(CouponClaimMetrics.REJECTED)
                        .tags("couponId", couponId, "reason", reason, "mode", "kafka")
                        .counter());
    }

    double processed(String couponId, String result) {
        return count(
                meterRegistry
                        .find(CouponClaimMetrics.PROCESSED)
                        .tags("couponId", couponId, "result", result, "mode", "kafka")
                        .counter());
    }

    private static double count(Counter counter) {
        return counter == null ? 0 : counter.count();
    }

    /** 토픽 처음부터 지금 끝까지 읽는다. 송신은 브로커 확인을 받은 뒤 반환하므로 이미 보낸 메시지는 모두 보인다. */
    List<ConsumerRecord<String, String>> readAll(String topic) {
        Map<String, Object> properties =
                KafkaTestUtils.consumerProps("reader-" + UUID.randomUUID(), "false", broker);
        List<ConsumerRecord<String, String>> records = new ArrayList<>();
        try (Consumer<String, String> consumer =
                new DefaultKafkaConsumerFactory<>(
                                properties, new StringDeserializer(), new StringDeserializer())
                        .createConsumer()) {
            List<TopicPartition> partitions =
                    consumer.partitionsFor(topic).stream()
                            .map(info -> new TopicPartition(topic, info.partition()))
                            .toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> endOffsets = consumer.endOffsets(partitions);
            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (System.nanoTime() < deadline
                    && partitions.stream()
                            .anyMatch(
                                    partition ->
                                            consumer.position(partition)
                                                    < endOffsets.get(partition))) {
                consumer.poll(Duration.ofMillis(200)).forEach(records::add);
            }
        }
        return records;
    }
}
