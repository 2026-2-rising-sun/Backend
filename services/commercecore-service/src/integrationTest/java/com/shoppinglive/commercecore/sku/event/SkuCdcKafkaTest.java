package com.shoppinglive.commercecore.sku.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.CommerceCoreServiceApplication;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("postgres")
@Tag("sku-cdc")
@SpringBootTest(
        classes = CommerceCoreServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "commercecore.sku.inventory-snapshot-delay=250ms")
class SkuCdcKafkaTest {
    private static final String TOPIC = "commerce.catalog.sku-changes.v1";
    private static final UUID SELLER_ID = UUID.fromString("3f2a1c00-0000-4000-8000-000000000001");

    @Autowired SkuService skuService;
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper objectMapper;

    @Value("${spring.kafka.bootstrap-servers}")
    String bootstrapServers;

    @Test
    @DisplayName("실제 Core 가격 변경과 자동 재고 배치가 Outbox를 거쳐 Kafka에 도착한다")
    void publishesCommittedSkuChangesThroughCdc() throws Exception {
        final long skuId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        final String key = "sku:" + skuId;
        try (final KafkaConsumer<String, String> consumer =
                new KafkaConsumer<>(consumerProperties())) {
            consumer.subscribe(List.of(TOPIC));
            assertThat(skuService.registerSku(skuId, 71, SELLER_ID, 10_000, 10)).isTrue();
            transactions.executeWithoutResult(
                    status -> {
                        skuService.changePrice(skuId, SELLER_ID, 30_000);
                        skuService.adjustAvailableStock(skuId, SELLER_ID, 100);
                        status.setRollbackOnly();
                    });
            assertThat(outboxRows(key)).isEmpty();

            skuService.changePrice(skuId, SELLER_ID, 20_000);
            transactions.executeWithoutResult(
                    status -> {
                        skuService.adjustAvailableStock(skuId, SELLER_ID, -3);
                        skuService.adjustAvailableStock(skuId, SELLER_ID, 2);
                    });

            final Map<String, ConsumerRecord<String, String>> records =
                    readSkuEvents(consumer, key);
            final List<OutboxRow> rows = outboxRows(key);
            assertThat(rows).hasSize(2);
            assertThat(records.keySet())
                    .containsExactlyInAnyOrderElementsOf(
                            rows.stream().map(OutboxRow::eventId).toList());
            for (final OutboxRow row : rows) {
                final ConsumerRecord<String, String> record = records.get(row.eventId());
                assertThat(record.topic()).isEqualTo(TOPIC);
                assertThat(record.key()).isEqualTo(key);
                assertThat(record.value()).isEqualTo(row.envelope());
                assertThat(header(record, "eventId")).isEqualTo(row.eventId());
                assertThat(header(record, "eventType")).isEqualTo(row.eventType());
                assertThat(row.relayPublished()).isFalse();
            }
            assertThat(rows.stream().map(OutboxRow::eventType))
                    .containsExactlyInAnyOrder("SkuPriceChanged", "SkuInventorySnapshotChanged");
            assertPayload(
                    rows,
                    "SkuPriceChanged",
                    Map.of("skuId", skuId, "price", 20_000, "priceVersion", 1));
            assertPayload(
                    rows,
                    "SkuInventorySnapshotChanged",
                    Map.of("skuId", skuId, "available", 9, "inventoryVersion", 2));
        }
    }

    private Map<String, Object> consumerProperties() {
        return Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                bootstrapServers,
                ConsumerConfig.GROUP_ID_CONFIG,
                "sku-cdc-test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest",
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                false,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class);
    }

    private Map<String, ConsumerRecord<String, String>> readSkuEvents(
            final KafkaConsumer<String, String> consumer, final String skuKey) {
        final Map<String, ConsumerRecord<String, String>> records = new LinkedHashMap<>();
        final Instant deadline = Instant.now().plusSeconds(30);
        while (records.size() < 2 && Instant.now().isBefore(deadline)) {
            for (final ConsumerRecord<String, String> record :
                    consumer.poll(Duration.ofMillis(250))) {
                if (skuKey.equals(record.key())) {
                    records.put(header(record, "eventId"), record);
                }
            }
        }
        return records;
    }

    private void assertPayload(
            final List<OutboxRow> rows, final String eventType, final Map<String, Object> fields)
            throws Exception {
        final OutboxRow row =
                rows.stream()
                        .filter(item -> item.eventType().equals(eventType))
                        .findFirst()
                        .orElseThrow();
        final JsonNode envelope = objectMapper.readTree(row.envelope());
        assertThat(envelope.path("aggregateId").asText()).isEqualTo("sku:" + fields.get("skuId"));
        assertThat(envelope.path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(envelope.path("payload")).isEqualTo(objectMapper.valueToTree(fields));
    }

    private List<OutboxRow> outboxRows(final String key) {
        return jdbc.query(
                """
                SELECT event_id, event_type, payload, published_at IS NOT NULL AS relay_published
                FROM event_outbox WHERE message_key = ?
                """,
                (row, index) ->
                        new OutboxRow(
                                row.getString("event_id"), row.getString("event_type"),
                                row.getString("payload"), row.getBoolean("relay_published")),
                key);
    }

    private static String header(final ConsumerRecord<String, String> record, final String name) {
        return new String(record.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
    }

    private record OutboxRow(
            String eventId, String eventType, String envelope, boolean relayPublished) {}
}
