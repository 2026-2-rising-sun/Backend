package com.shoppinglive.catalog.product.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.common.events.EventEnvelope;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Optional;

/**
 * Core가 보낸 SKU의 현재 가격 또는 주문 가능 재고.
 *
 * <p>같은 SKU의 이벤트는 같은 키로 순서대로 오고 값이 변화량이 아니라 전체이므로, 받은 순서대로 덮어쓰면 다시 받아도 마지막 값이 남는다.
 */
public record SkuChangeEventMessage(long skuId, Type type, long value) {
    public static final String TOPIC = "commerce.catalog.sku-changes.v1";
    private static final String SOURCE = "commercecore-service";
    private static final String PRICE_CHANGED = "SkuPriceChanged";
    private static final String STOCK_CHANGED = "SkuInventorySnapshotChanged";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public enum Type {
        PRICE,
        STOCK
    }

    /** 재입고처럼 Catalog가 쓰지 않는 이벤트면 비어 있다. */
    static Optional<SkuChangeEventMessage> parse(String key, String raw) {
        if (raw == null) throw new InvalidMessageException("메시지 값이 비어 있습니다.", null);
        try {
            JsonNode root = MAPPER.readTree(raw);
            String eventType = root.path("eventType").asText();
            if (eventType.isBlank()) {
                throw new IllegalArgumentException("이벤트 종류가 없습니다.");
            }
            if (!eventType.equals(PRICE_CHANGED) && !eventType.equals(STOCK_CHANGED)) {
                return Optional.empty();
            }
            JsonNode payload = root.path("payload");
            var envelope =
                    new EventEnvelope<>(
                            root.path("eventId").asText(),
                            eventType,
                            (int) number(root, "schemaVersion", 1, 1),
                            root.path("source").asText(),
                            root.path("aggregateId").asText(),
                            Instant.parse(root.path("occurredAt").asText()),
                            payload);
            long skuId = number(payload, "skuId", 1, Long.MAX_VALUE);
            String expectedKey = "sku:" + skuId;
            if (!SOURCE.equals(envelope.source())
                    || !expectedKey.equals(envelope.aggregateId())
                    || !expectedKey.equals(key)) {
                throw new IllegalArgumentException("발행 서비스나 SKU 키가 계약과 다릅니다.");
            }
            if (eventType.equals(PRICE_CHANGED)) {
                number(payload, "priceVersion", 1, Long.MAX_VALUE);
                return Optional.of(
                        new SkuChangeEventMessage(
                                skuId, Type.PRICE, number(payload, "price", 1, Long.MAX_VALUE)));
            }
            number(payload, "inventoryVersion", 1, Long.MAX_VALUE);
            return Optional.of(
                    new SkuChangeEventMessage(
                            skuId, Type.STOCK, number(payload, "available", 0, Integer.MAX_VALUE)));
        } catch (JsonProcessingException | IllegalArgumentException | DateTimeException failure) {
            throw new InvalidMessageException("SKU 변경 이벤트가 계약과 다릅니다.", failure);
        }
    }

    private static long number(JsonNode node, String field, long min, long max) {
        JsonNode value = node.path(field);
        if (!value.isIntegralNumber()
                || !value.canConvertToLong()
                || value.longValue() < min
                || value.longValue() > max) {
            throw new IllegalArgumentException(field + " 값이 올바르지 않습니다.");
        }
        return value.longValue();
    }

    /** 다시 읽어도 결과가 같으므로 재시도하지 않고 DLT로 보낸다. */
    public static final class InvalidMessageException extends RuntimeException {
        InvalidMessageException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
