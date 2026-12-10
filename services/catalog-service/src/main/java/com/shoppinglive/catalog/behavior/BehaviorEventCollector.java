package com.shoppinglive.catalog.behavior;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.common.events.EventEnvelope;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 검사를 통과한 행동 기록을 Catalog {@code event_outbox} 에 공통 봉투로 남긴다. Kafka 로는 Debezium(CDC)이 보내므로 이 토픽은 공통
 * relay 대상에서 뺀다.
 *
 * <p>공통 {@code EventOutbox.append}(JPA 저장)를 쓰지 않는다. 이미 저장된 eventId 가 하나라도 섞이면 UNIQUE 위반으로 같이 온 새
 * 기록까지 잃기 때문이다. {@code ON CONFLICT DO NOTHING} 으로 건너뛰고, 건너뛴 기록도 이미 저장된 것이므로 accepted 로 센다.
 *
 * <p>충돌 열 {@code (event_id)} 를 적지 않은 것은 통합 테스트의 H2 가 그 문법을 받지 않아서다. 이 표에서 충돌할 수 있는 유일 제약은 event_id
 * 뿐이라(id 는 DB 가 만든다) 뜻은 같다.
 */
@Component
public class BehaviorEventCollector {
    static final String TOPIC = "catalog.behavior.v1";

    private static final String INSERT =
            """
            INSERT INTO event_outbox (event_id, event_type, topic, message_key, payload, created_at)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT DO NOTHING
            """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public BehaviorEventCollector(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this(jdbc, objectMapper, Clock.systemUTC());
    }

    BehaviorEventCollector(JdbcTemplate jdbc, ObjectMapper objectMapper, Clock clock) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public BehaviorEventResult collect(List<JsonNode> items, String memberId) {
        Instant receivedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        // 같은 요청 안의 같은 eventId 는 처음 것만 남긴다. 버린 사본도 형식은 맞으므로 accepted 로 센다.
        Map<String, EventEnvelope<Map<String, Object>>> eventsById = new LinkedHashMap<>();
        int rejected = 0;
        for (JsonNode item : items) {
            var event = BehaviorEventParser.parse(item, memberId, receivedAt);
            if (event.isEmpty()) {
                rejected++;
                continue;
            }
            eventsById.putIfAbsent(event.get().eventId(), event.get());
        }
        store(eventsById.values(), receivedAt);
        return new BehaviorEventResult(items.size() - rejected, rejected);
    }

    private void store(Iterable<EventEnvelope<Map<String, Object>>> events, Instant receivedAt) {
        Timestamp createdAt = Timestamp.from(receivedAt);
        List<Object[]> rows = new ArrayList<>();
        for (var event : events) {
            rows.add(
                    new Object[] {
                        event.eventId(),
                        event.eventType(),
                        TOPIC,
                        event.aggregateId(),
                        serialize(event),
                        createdAt
                    });
        }
        if (!rows.isEmpty()) jdbc.batchUpdate(INSERT, rows);
    }

    private String serialize(EventEnvelope<Map<String, Object>> event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("행동 기록을 직렬화할 수 없습니다: " + event.eventType(), e);
        }
    }
}
