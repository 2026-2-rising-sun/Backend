package com.shoppinglive.catalog.product.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.shoppinglive.catalog.security.CatalogSecuritySupport;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;

@SpringBootTest(
        properties = {
            "spring.kafka.listener.auto-startup=true",
            "catalog.legacy-events.enabled=false",
            "catalog.events.consumer.retry-interval=10ms",
            "spring.datasource.url=jdbc:h2:mem:sku_change_kafka;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE"
        })
@EmbeddedKafka(
        partitions = 1,
        topics = {SkuChangeEventMessage.TOPIC, SkuChangeEventKafkaTest.DLT},
        bootstrapServersProperty = "spring.kafka.bootstrap-servers")
class SkuChangeEventKafkaTest extends CatalogSecuritySupport {
    static final String DLT = SkuChangeEventMessage.TOPIC + ".catalog.dlt";

    @Autowired EmbeddedKafkaBroker broker;
    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("잘못된 메시지는 DLT로 보내고 모르는 SKU는 넘어간 뒤 다음 가격과 재고를 반영한다")
    void continuesAfterBrokenAndUnknownMessages() throws Exception {
        jdbc.update(
                """
                INSERT INTO product (id, seller_id, registration_key, name, description, image_key,
                                     publication_status, version, created_at, updated_at)
                VALUES (1, 'seller', 'key', '니트', '면', 'image', 'PUBLIC', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        jdbc.update(
                "INSERT INTO display_sku (product_id, unit_price, available, core_synced) VALUES (1, 19000, 5, TRUE)");
        long skuId = jdbc.queryForObject("SELECT sku_id FROM display_sku", Long.class);
        String broken = stock(skuId, -1);

        try (var producer =
                new KafkaProducer<String, String>(
                        Map.of(
                                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                broker.getBrokersAsString(),
                                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
                                StringSerializer.class,
                                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,
                                StringSerializer.class))) {
            send(producer, skuId, broken);
            send(producer, skuId + 1, stock(skuId + 1, 3));
            send(producer, skuId, price(skuId, 12000));
            send(producer, skuId, stock(skuId, 0));
        }

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(
                        () ->
                                assertThat(
                                                jdbc.queryForMap(
                                                        """
                                                        SELECT s.unit_price, s.available, p.publication_status
                                                        FROM display_sku s JOIN product p ON p.id = s.product_id
                                                        """))
                                        .containsEntry("unit_price", 12000L)
                                        .containsEntry("available", 0)
                                        .containsEntry("publication_status", "SOLD_OUT"));
        assertThat(deadLetter()).isEqualTo(broken);
    }

    private String deadLetter() {
        var factory =
                new DefaultKafkaConsumerFactory<String, String>(
                        Map.of(
                                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                broker.getBrokersAsString(),
                                ConsumerConfig.GROUP_ID_CONFIG,
                                "sku-change-dlt-test",
                                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                                "earliest",
                                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                                StringDeserializer.class,
                                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                                StringDeserializer.class));
        try (var consumer = factory.createConsumer()) {
            broker.consumeFromAnEmbeddedTopic(consumer, DLT);
            return KafkaTestUtils.getSingleRecord(consumer, DLT, Duration.ofSeconds(10)).value();
        }
    }

    private static void send(KafkaProducer<String, String> producer, long skuId, String event)
            throws Exception {
        producer.send(new ProducerRecord<>(SkuChangeEventMessage.TOPIC, "sku:" + skuId, event))
                .get(10, TimeUnit.SECONDS);
    }

    private static String price(long skuId, long price) {
        return event(skuId, "SkuPriceChanged", "\"price\":" + price + ",\"priceVersion\":1");
    }

    private static String stock(long skuId, int available) {
        return event(
                skuId,
                "SkuInventorySnapshotChanged",
                "\"available\":" + available + ",\"inventoryVersion\":1");
    }

    private static String event(long skuId, String type, String values) {
        return """
                {"eventId":"%s","eventType":"%s","schemaVersion":1,"source":"commercecore-service",
                 "aggregateId":"sku:%d","occurredAt":"2026-12-13T01:00:00Z","payload":{"skuId":%d,%s}}
                """
                .formatted(UUID.randomUUID(), type, skuId, skuId, values);
    }
}
