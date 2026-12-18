package com.shoppinglive.analytics.behavior;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.mock.MockProducerFactory;

class BehaviorEventCollectorTest {
    private static final Instant OCCURRED_AT = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    private static final ObjectMapper MAPPER =
            new ObjectMapper()
                    .findAndRegisterModules()
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final MockProducer<String, String> producer =
            new MockProducer<>(true, null, new StringSerializer(), new StringSerializer()) {
                // KafkaTemplate은 보낼 때마다 닫는다. 실제 factory의 공유 producer처럼 무시한다.
                @Override
                public void close(Duration timeout) {}
            };
    private final BehaviorEventCollector collector =
            new BehaviorEventCollector(
                    new KafkaTemplate<>(new MockProducerFactory<>(() -> producer)), MAPPER);

    private static ObjectNode event(String eventId, String eventType) {
        ObjectNode item =
                MAPPER.createObjectNode()
                        .put("eventId", eventId)
                        .put("eventType", eventType)
                        .put("occurredAt", OCCURRED_AT.toString())
                        .put("visitorId", "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c")
                        .put("sessionId", "c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e")
                        .put("screen", "PRODUCT_DETAIL");
        switch (eventType) {
            case "PAGE_VIEW" -> item.put("referrerScreen", "HOME");
            case "PRODUCT_DETAIL_VIEW" -> item.put("productId", 501).put("entry", "HOME");
            case "BANNER_IMPRESSION", "BANNER_CLICK" ->
                    item.put("screen", "HOME")
                            .put("bannerId", "sugyeol")
                            .put("slot", "HOME_BRAND_TOP")
                            .put("position", 1);
            case "COPY_IMPRESSION", "COPY_CLICK" ->
                    item.put("screen", "HOME")
                            .put("experimentKey", "benefit-label-v1")
                            .put("group", "B")
                            .put("copyId", "free-shipping")
                            .put("productId", 501);
            default -> item.put("productId", 501).put("action", "BUY_NOW").put("quantity", 1);
        }
        return item;
    }

    @Test
    @DisplayName(
            "[ANA-BEHAVIOR-01][ANA-BEHAVIOR-02] 한 요청 안의 같은 eventId는 한 번만 보내고 틀린 항목만 rejected로 센다")
    void sendsEventIdOncePerRequest() {
        String eventId = "7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21";
        var result =
                collector.collect(
                        List.of(
                                event(eventId, "PURCHASE_CLICK"),
                                event(eventId, "PURCHASE_CLICK"),
                                event("bad-id", "PURCHASE_CLICK")),
                        null);

        assertThat(result).isEqualTo(new BehaviorEventResult(2, 1));
        assertThat(producer.history()).hasSize(1);
    }

    @Test
    @DisplayName("[ANA-BEHAVIOR-06] 메시지는 행동 토픽, eventId 키, 공통 봉투 본문이며 개인정보 항목이 없다")
    void sendsEnvelopeWithoutPersonalData() throws Exception {
        ObjectNode item =
                event("7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21", "PURCHASE_CLICK")
                        .put("memberId", "99999999-9999-4999-8999-999999999999")
                        .put("name", "홍길동")
                        .put("email", "buyer@example.com")
                        .put("phone", "010-0000-0000")
                        .put("ip", "203.0.113.1")
                        .put("userAgent", "Mozilla/5.0");

        collector.collect(List.of(item), "11111111-1111-4111-8111-111111111111");

        ProducerRecord<String, String> message = producer.history().getFirst();
        assertThat(message.topic()).isEqualTo("analytics.behavior.v1");
        assertThat(message.key()).isEqualTo("7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21");
        JsonNode event = MAPPER.readTree(message.value());
        String receivedAt = event.at("/payload/receivedAt").asText();
        assertThat(Instant.parse(receivedAt)).isAfterOrEqualTo(OCCURRED_AT);
        assertThat(event)
                .isEqualTo(
                        MAPPER.readTree(
                                """
                                {
                                  "eventId": "7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21",
                                  "eventType": "PURCHASE_CLICK",
                                  "schemaVersion": 1,
                                  "source": "analytics-service",
                                  "aggregateId": "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c",
                                  "occurredAt": "%s",
                                  "payload": {
                                    "visitorId": "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c",
                                    "sessionId": "c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e",
                                    "memberId": "11111111-1111-4111-8111-111111111111",
                                    "screen": "PRODUCT_DETAIL",
                                    "receivedAt": "%s",
                                    "productId": 501,
                                    "action": "BUY_NOW",
                                    "quantity": 1
                                  }
                                }
                                """
                                        .formatted(OCCURRED_AT, receivedAt)));
    }

    @Test
    @DisplayName("[ANA-BEHAVIOR-07] 브로커가 저장을 확인하지 못하면 503이다")
    void failsWhenBrokerDoesNotConfirm() {
        producer.sendException = new TimeoutException("브로커 응답 없음");

        assertThatThrownBy(
                        () ->
                                collector.collect(
                                        List.of(
                                                event(
                                                        "7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21",
                                                        "PAGE_VIEW")),
                                        null))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test
    @DisplayName("일곱 종류의 메시지를 YAML 계약 검증 표본으로 내보낸다")
    void exportsMessagesForContractValidation() throws Exception {
        var types =
                List.of(
                        "PAGE_VIEW",
                        "PRODUCT_DETAIL_VIEW",
                        "PURCHASE_CLICK",
                        "BANNER_IMPRESSION",
                        "BANNER_CLICK",
                        "COPY_IMPRESSION",
                        "COPY_CLICK");
        for (int index = 0; index < types.size(); index++) {
            collector.collect(
                    List.of(event("7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e2" + index, types.get(index))),
                    null);
        }
        Path directory = Path.of("build/contract-samples");
        Files.createDirectories(directory);
        for (ProducerRecord<String, String> message : producer.history()) {
            JsonNode payload = MAPPER.readTree(message.value());
            String type = payload.get("eventType").asText();
            MAPPER.writeValue(
                    directory.resolve("analytics-behavior-" + type + ".json").toFile(),
                    Map.of(
                            "contract",
                            "analytics-behavior.yaml",
                            "message",
                            type,
                            "payload",
                            payload));
        }
        assertThat(producer.history()).hasSize(types.size());
    }
}
