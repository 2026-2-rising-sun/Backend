package com.shoppinglive.notification.commerce.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.notification.event.InvalidEventMessageException;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;

/** Core가 보낸 이벤트 한 건. 알림에 쓰는 값이 없거나 잘못됐으면 {@link InvalidEventMessageException}을 던진다. */
record CommerceEvent(String eventId, String eventType, Instant occurredAt, JsonNode payload) {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    // commerce-service는 서비스를 나누기 전에 보낸 쿠폰 이벤트의 값이다.
    private static final Set<String> SOURCES = Set.of("commercecore-service", "commerce-service");

    /** 알림에 쓰지 않는 종류면 비어 있다. */
    static Optional<CommerceEvent> parse(
            ConsumerRecord<String, String> record, Set<String> usedEventTypes) {
        JsonNode root = readRoot(record.value());
        String eventType = text(root, "eventType");
        if (!usedEventTypes.contains(eventType)) {
            return Optional.empty();
        }
        if (!SOURCES.contains(text(root, "source")) || number(root, "schemaVersion", 1) != 1) {
            throw invalid("지원하지 않는 이벤트 봉투입니다");
        }
        if (!text(root, "aggregateId").equals(record.key())) {
            throw invalid("메시지 key가 대상 식별자와 일치하지 않습니다");
        }
        return Optional.of(
                new CommerceEvent(
                        uuid(root, "eventId"),
                        eventType,
                        instant(root, "occurredAt"),
                        root.path("payload")));
    }

    String memberId() {
        return uuid(payload, "memberId");
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isTextual() || value.textValue().isBlank()) {
            throw invalid("필수 문자열이 없습니다: " + field);
        }
        return value.textValue();
    }

    static Optional<String> optionalText(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isNull() || value.isMissingNode()
                ? Optional.empty()
                : Optional.of(text(node, field));
    }

    static long number(JsonNode node, String field, long min) {
        JsonNode value = node.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < min) {
            throw invalid("정수 값이 올바르지 않습니다: " + field);
        }
        return value.longValue();
    }

    static Instant instant(JsonNode node, String field) {
        try {
            return Instant.parse(text(node, field));
        } catch (DateTimeException failure) {
            throw invalid("시각 형식이 올바르지 않습니다: " + field);
        }
    }

    static InvalidEventMessageException invalid(String reason) {
        return new InvalidEventMessageException(reason);
    }

    static String limited(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength - 1) + "…";
    }

    static String money(long amount) {
        return String.format(Locale.KOREA, "%,d원", amount);
    }

    private static String uuid(JsonNode node, String field) {
        String value = text(node, field);
        try {
            if (UUID.fromString(value).toString().equals(value)) {
                return value;
            }
        } catch (IllegalArgumentException malformed) {
            // 아래에서 같은 예외로 알린다.
        }
        throw invalid("UUID가 올바르지 않습니다: " + field);
    }

    private static JsonNode readRoot(String raw) {
        if (raw == null) {
            throw invalid("메시지가 비어 있습니다");
        }
        try {
            return MAPPER.readTree(raw);
        } catch (JsonProcessingException failure) {
            throw invalid("JSON을 읽을 수 없습니다");
        }
    }
}
