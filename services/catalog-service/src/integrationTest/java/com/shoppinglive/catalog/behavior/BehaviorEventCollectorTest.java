package com.shoppinglive.catalog.behavior;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** H2 로 확인한다. 같은 테스트를 PostgreSQL 로도 돌리는 판은 {@link BehaviorEventCollectorPostgresTest} 다. */
class BehaviorEventCollectorTest {
    private static final Instant NOW = Instant.parse("2026-12-09T03:12:47.004Z");
    private static final ObjectMapper MAPPER =
            new ObjectMapper()
                    .findAndRegisterModules()
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private JdbcTemplate jdbc;
    private BehaviorEventCollector collector;

    /** Flyway 를 적용한 빈 Catalog DB. */
    DataSource catalogDatabase() {
        var source =
                new DriverManagerDataSource(
                        "jdbc:h2:mem:behavior_"
                                + UUID.randomUUID()
                                + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
                        "sa",
                        "");
        Flyway.configure().dataSource(source).load().migrate();
        return source;
    }

    @BeforeEach
    void prepare() {
        jdbc = new JdbcTemplate(catalogDatabase());
        collector = new BehaviorEventCollector(jdbc, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static ObjectNode event(String eventId, String eventType) {
        ObjectNode item =
                MAPPER.createObjectNode()
                        .put("eventId", eventId)
                        .put("eventType", eventType)
                        .put("occurredAt", "2026-12-09T03:12:45.120Z")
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

    private List<Map<String, Object>> rows() {
        return jdbc.queryForList("SELECT * FROM event_outbox ORDER BY id");
    }

    @Test
    @DisplayName("이미 저장된 eventId는 건너뛰어도 같이 온 새 기록은 저장하고 둘 다 accepted로 센다")
    void skipsStoredEventIdWithoutLosingNewOnes() {
        String first = "7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21";
        String second = "7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e22";
        assertThat(collector.collect(List.of(event(first, "PURCHASE_CLICK")), null))
                .isEqualTo(new BehaviorEventResult(1, 0));

        var result =
                collector.collect(
                        List.of(event(first, "PURCHASE_CLICK"), event(second, "PAGE_VIEW")), null);

        assertThat(result).isEqualTo(new BehaviorEventResult(2, 0));
        assertThat(rows()).extracting(row -> row.get("event_id")).containsExactly(first, second);
    }

    @Test
    @DisplayName("한 요청 안의 같은 eventId는 한 행만 남기고 틀린 항목만 rejected로 센다")
    void keepsOneRowPerEventIdInRequest() {
        String eventId = "7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21";
        var result =
                collector.collect(
                        List.of(
                                event(eventId, "PURCHASE_CLICK"),
                                event(eventId, "PURCHASE_CLICK"),
                                event("bad-id", "PURCHASE_CLICK")),
                        null);

        assertThat(result).isEqualTo(new BehaviorEventResult(2, 1));
        assertThat(rows()).hasSize(1);
    }

    @Test
    @DisplayName("저장 행은 행동 토픽, 방문자 키, 공통 봉투 본문이며 개인정보 열과 항목이 없다")
    void storesEnvelopeRowWithoutPersonalData() throws Exception {
        ObjectNode item =
                event("7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21", "PURCHASE_CLICK")
                        .put("memberId", "99999999-9999-4999-8999-999999999999")
                        .put("name", "홍길동")
                        .put("email", "buyer@example.com")
                        .put("phone", "010-0000-0000")
                        .put("ip", "203.0.113.1")
                        .put("userAgent", "Mozilla/5.0");

        collector.collect(List.of(item), "11111111-1111-4111-8111-111111111111");

        Map<String, Object> row = rows().get(0);
        assertThat(row.keySet())
                .containsExactlyInAnyOrder(
                        "id",
                        "event_id",
                        "event_type",
                        "topic",
                        "message_key",
                        "payload",
                        "created_at",
                        "published_at",
                        "attempts",
                        "last_error");
        assertThat(row)
                .containsEntry("event_type", "PURCHASE_CLICK")
                .containsEntry("topic", "catalog.behavior.v1")
                .containsEntry("message_key", "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c");
        assertThat(MAPPER.readTree((String) row.get("payload")))
                .isEqualTo(
                        MAPPER.readTree(
                                """
                                {
                                  "eventId": "7b0e2c1a-4f1d-4c2e-9a51-3d7f6c0b8e21",
                                  "eventType": "PURCHASE_CLICK",
                                  "schemaVersion": 1,
                                  "source": "catalog-service",
                                  "aggregateId": "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c",
                                  "occurredAt": "2026-12-09T03:12:45.120Z",
                                  "payload": {
                                    "visitorId": "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c",
                                    "sessionId": "c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e",
                                    "memberId": "11111111-1111-4111-8111-111111111111",
                                    "screen": "PRODUCT_DETAIL",
                                    "receivedAt": "2026-12-09T03:12:47.004Z",
                                    "productId": 501,
                                    "action": "BUY_NOW",
                                    "quantity": 1
                                  }
                                }
                                """));
    }

    @Test
    @DisplayName("일곱 종류의 저장 본문을 YAML 계약 검증 표본으로 내보낸다")
    void exportsStoredPayloadsForContractValidation() throws Exception {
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
        for (Map<String, Object> row : rows()) {
            JsonNode payload = MAPPER.readTree((String) row.get("payload"));
            String type = payload.get("eventType").asText();
            MAPPER.writeValue(
                    directory.resolve("catalog-behavior-" + type + ".json").toFile(),
                    Map.of(
                            "contract",
                            "catalog-behavior.yaml",
                            "message",
                            type,
                            "payload",
                            payload));
        }
        assertThat(rows()).hasSize(types.size());
    }
}
