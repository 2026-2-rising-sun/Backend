package com.shoppinglive.commercecore.payment.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.shoppinglive.common.core.*;
import java.util.*;

/** 입력 형태·생략 수량까지 원문에 고정한다. 잔여 전량 확장은 접수 트랜잭션에서만 한다. */
public record RefundSelection(
        String mode, List<Item> items, List<Long> cartItemIds, Long expectedAmount) {
    public record Item(long orderId, Integer quantity) {}

    public static RefundSelection parse(JsonNode body) {
        if (body == null) return new RefundSelection("ALL", List.of(), List.of(), null);
        requireObjectWithAllowedFields(body, Set.of("items", "cartItemIds", "expectedAmount"));
        boolean hasItems = body.has("items");
        boolean hasCartItemIds = body.has("cartItemIds");
        if (hasItems == hasCartItemIds) throw invalid();

        Long expectedAmount = null;
        if (body.has("expectedAmount")) {
            expectedAmount = integer(body.get("expectedAmount"), 0);
        }
        if (hasItems) {
            return new RefundSelection(
                    "ITEMS", parseItems(body.get("items")), List.of(), expectedAmount);
        }
        return new RefundSelection(
                "CART", List.of(), parseCartItemIds(body.get("cartItemIds")), expectedAmount);
    }

    private static List<Item> parseItems(JsonNode values) {
        requireSelectionArray(values);
        var itemsByOrderId = new TreeMap<Long, Item>();
        for (JsonNode value : values) {
            requireObjectWithAllowedFields(value, Set.of("orderId", "quantity"));
            long orderId = integer(value.get("orderId"), 1);
            Integer quantity = null;
            if (value.has("quantity")) {
                long requestedQuantity = integer(value.get("quantity"), 1);
                if (requestedQuantity > Integer.MAX_VALUE) throw invalid();
                quantity = (int) requestedQuantity;
            }
            if (itemsByOrderId.containsKey(orderId)) {
                throw invalid();
            }
            itemsByOrderId.put(orderId, new Item(orderId, quantity));
        }
        return List.copyOf(itemsByOrderId.values());
    }

    private static List<Long> parseCartItemIds(JsonNode values) {
        requireSelectionArray(values);
        var cartItemIds = new TreeSet<Long>();
        for (JsonNode value : values) {
            long cartItemId = integer(value, 1);
            if (!cartItemIds.add(cartItemId)) throw invalid();
        }
        return List.copyOf(cartItemIds);
    }

    private static void requireObjectWithAllowedFields(JsonNode value, Set<String> allowedFields) {
        if (!value.isObject()) throw invalid();
        var fieldNames = value.fieldNames();
        while (fieldNames.hasNext()) {
            if (!allowedFields.contains(fieldNames.next())) throw invalid();
        }
    }

    private static void requireSelectionArray(JsonNode values) {
        if (!values.isArray() || values.isEmpty() || values.size() > 100) throw invalid();
    }

    private static long integer(JsonNode node, long minimum) {
        if (node == null
                || !node.isIntegralNumber()
                || !node.canConvertToLong()
                || node.longValue() < minimum) throw invalid();
        return node.longValue();
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.INVALID_REQUEST, "환불 항목·수량·예상 금액 형식이 올바르지 않습니다.");
    }
}
