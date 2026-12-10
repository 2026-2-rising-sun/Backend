package com.shoppinglive.catalog.behavior;

import com.fasterxml.jackson.databind.JsonNode;
import com.shoppinglive.common.events.EventEnvelope;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 화면이 보낸 행동 기록 한 건을 검사해 Kafka 로 나갈 공통 봉투로 바꾼다. 규칙은 docs/design-docs/flows/behavior-log.md 의 수집 API
 * 를 따른다.
 *
 * <p>정해 둔 항목만 옮겨 담는다. 화면이 보낸 memberId, 이름, 연락처 같은 다른 항목은 저장하지 않는다.
 */
final class BehaviorEventParser {
    static final String SOURCE = "catalog-service";
    static final int SCHEMA_VERSION = 1;

    private static final Pattern UUID_FORMAT =
            Pattern.compile(
                    "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Set<String> SCREENS =
            Set.of(
                    "HOME",
                    "PRODUCT_DETAIL",
                    "CART",
                    "CHECKOUT",
                    "ORDER_RESULT",
                    "COUPONS",
                    "LIVE",
                    "OTHER");
    private static final Set<String> ENTRIES = Set.of("HOME", "LIVE", "CART", "DIRECT", "OTHER");
    private static final Set<String> ACTIONS = Set.of("BUY_NOW", "ADD_TO_CART");
    private static final Set<String> BANNER_SLOTS =
            Set.of("HOME_HERO", "HOME_BRAND_TOP", "HOME_BRAND_BOTTOM", "HOME_EXHIBITION");

    private static final Set<String> COPY_GROUPS = Set.of("A", "B");

    /**
     * bannerId, experimentKey, copyId 의 형식. GET /v1/banners 의 bannerId, 기획전 ID(숫자나 소문자 slug), GET
     * /v1/experiments/{experimentKey}/assignment 의 실험 키가 이 형식에 맞는다.
     */
    private static final Pattern SLUG = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");

    private static final Duration MAX_FUTURE = Duration.ofMinutes(5);
    private static final Duration MAX_PAST = Duration.ofHours(24);

    private BehaviorEventParser() {}

    /** 규칙에 맞지 않으면 비어 있다. memberId 는 서버가 토큰에서 확인한 값만 받는다. */
    static Optional<EventEnvelope<Map<String, Object>>> parse(
            JsonNode item, String memberId, Instant receivedAt) {
        if (!item.isObject()) return Optional.empty();
        String eventId = uuid(item, "eventId");
        String visitorId = uuid(item, "visitorId");
        String sessionId = uuid(item, "sessionId");
        String eventType = text(item, "eventType");
        String screen = oneOf(item, "screen", SCREENS);
        Instant occurredAt = occurredAt(item, receivedAt);
        if (eventId == null
                || visitorId == null
                || sessionId == null
                || eventType == null
                || screen == null
                || occurredAt == null) {
            return Optional.empty();
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("visitorId", visitorId);
        payload.put("sessionId", sessionId);
        payload.put("memberId", memberId);
        payload.put("screen", screen);
        payload.put("receivedAt", receivedAt);
        if (!putEventFields(eventType, item, payload)) return Optional.empty();

        return Optional.of(
                new EventEnvelope<>(
                        eventId,
                        eventType,
                        SCHEMA_VERSION,
                        SOURCE,
                        visitorId,
                        occurredAt,
                        payload));
    }

    /** 모르는 eventType 이거나 이벤트별 항목이 틀리면 false. 선택 항목은 없으면 null 로 둔다. */
    private static boolean putEventFields(
            String eventType, JsonNode item, Map<String, Object> payload) {
        switch (eventType) {
            case "PAGE_VIEW" -> {
                if (!isAbsent(item, "referrerScreen")
                        && oneOf(item, "referrerScreen", SCREENS) == null) return false;
                payload.put("referrerScreen", oneOf(item, "referrerScreen", SCREENS));
                return true;
            }
            case "PRODUCT_DETAIL_VIEW" -> {
                Long productId = productId(item);
                if (productId == null) return false;
                if (!isAbsent(item, "entry") && oneOf(item, "entry", ENTRIES) == null) return false;
                payload.put("productId", productId);
                payload.put("entry", oneOf(item, "entry", ENTRIES));
                return true;
            }
            case "PURCHASE_CLICK" -> {
                Long productId = productId(item);
                String action = oneOf(item, "action", ACTIONS);
                Integer quantity = intInRange(item, "quantity", 1, 99);
                if (productId == null || action == null || quantity == null) return false;
                payload.put("productId", productId);
                payload.put("action", action);
                payload.put("quantity", quantity);
                return true;
            }
            case "BANNER_IMPRESSION", "BANNER_CLICK" -> {
                String bannerId = slug(item, "bannerId");
                String slot = oneOf(item, "slot", BANNER_SLOTS);
                Integer position = intInRange(item, "position", 1, 99);
                if (!"HOME".equals(payload.get("screen"))
                        || bannerId == null
                        || slot == null
                        || position == null) {
                    return false;
                }
                payload.put("bannerId", bannerId);
                payload.put("slot", slot);
                payload.put("position", position);
                return true;
            }
            case "COPY_IMPRESSION", "COPY_CLICK" -> {
                String experimentKey = slug(item, "experimentKey");
                String group = oneOf(item, "group", COPY_GROUPS);
                String copyId = slug(item, "copyId");
                Long productId = productId(item);
                if (experimentKey == null || group == null || copyId == null || productId == null) {
                    return false;
                }
                payload.put("experimentKey", experimentKey);
                payload.put("group", group);
                payload.put("copyId", copyId);
                payload.put("productId", productId);
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private static Integer intInRange(JsonNode item, String field, int min, int max) {
        JsonNode value = item.get(field);
        if (value == null
                || !value.isIntegralNumber()
                || !value.canConvertToInt()
                || value.intValue() < min
                || value.intValue() > max) {
            return null;
        }
        return value.intValue();
    }

    private static boolean isAbsent(JsonNode item, String field) {
        JsonNode value = item.get(field);
        return value == null || value.isNull();
    }

    private static String text(JsonNode item, String field) {
        JsonNode value = item.get(field);
        return value != null && value.isTextual() ? value.textValue() : null;
    }

    private static String slug(JsonNode item, String field) {
        String value = text(item, field);
        return value != null && SLUG.matcher(value).matches() ? value : null;
    }

    private static String oneOf(JsonNode item, String field, Set<String> allowed) {
        String value = text(item, field);
        return value != null && allowed.contains(value) ? value : null;
    }

    /** 대소문자만 다른 같은 ID 가 따로 저장되지 않게 소문자로 맞춘다. */
    private static String uuid(JsonNode item, String field) {
        String value = text(item, field);
        return value != null && UUID_FORMAT.matcher(value).matches()
                ? value.toLowerCase(Locale.ROOT)
                : null;
    }

    private static Long productId(JsonNode item) {
        JsonNode value = item.get("productId");
        if (value == null
                || !value.isIntegralNumber()
                || !value.canConvertToLong()
                || value.longValue() < 1) {
            return null;
        }
        return value.longValue();
    }

    /** 브라우저 시계를 믿되, 받은 시각보다 5분 넘게 미래이거나 24시간 넘게 과거인 기록은 시계 오류나 묵은 재전송으로 본다. */
    private static Instant occurredAt(JsonNode item, Instant receivedAt) {
        String value = text(item, "occurredAt");
        if (value == null) return null;
        Instant occurredAt;
        try {
            occurredAt = Instant.parse(value);
        } catch (DateTimeParseException invalid) {
            return null;
        }
        if (occurredAt.isAfter(receivedAt.plus(MAX_FUTURE))
                || occurredAt.isBefore(receivedAt.minus(MAX_PAST))) {
            return null;
        }
        return occurredAt;
    }
}
