package com.shoppinglive.payment.refund.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * {@code commerce.refund.requests.v1} 메시지를 읽어 요청 payload를 고치지 않고 돌려준다. 계약 원본은 {@code
 * contracts/events/commerce-refund-requests.yaml}.
 *
 * <p>요청 계약을 어긴 메시지(봉투·키·필드 집합·값 형식)는 결과를 만들지 않고 {@link InvalidRefundRequestException}으로 DLT에 보낸다.
 * 요청 원문은 결과에 싣지 않으므로(#501) Payment가 쓰지 않는 {@code orderItems} 내부는 검사하지 않는다. 결제 없음 같은 업무 판단은 하지 않는다.
 */
public final class RefundRequestParser {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> ENVELOPE =
            Set.of(
                    "eventId",
                    "eventType",
                    "schemaVersion",
                    "source",
                    "aggregateId",
                    "occurredAt",
                    "payload");
    // 요청 계약의 필드만 허용한다.
    private static final Set<String> REQUIRED =
            Set.of(
                    "refundRequestId",
                    "orderRef",
                    "purpose",
                    "reason",
                    "currency",
                    "amount",
                    "items",
                    "requestedAt");

    /** 이전 형식의 요청에만 있다. 없으면 주문번호로 결제를 찾는다. */
    private static final String PAYMENT_ID = "paymentId";

    private static final Pattern ORDER_REF = Pattern.compile("[A-Za-z0-9_-]{6,50}");
    private static final Pattern REFUND_REQUEST_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Set<String> PURPOSES = Set.of("USER_REFUND", "SYSTEM_COMPENSATION");
    private static final Set<String> REASONS =
            Set.of("CUSTOMER_REQUEST", "APPROVAL_UNKNOWN", "LATE_APPROVAL");

    private RefundRequestParser() {}

    public static JsonNode parse(String key, String value) {
        JsonNode event;
        try {
            event = JSON.readTree(value);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new InvalidRefundRequestException("JSON이 아닙니다.", e);
        }
        require(event != null && hasExactly(event, ENVELOPE), "봉투 필드가 계약과 다릅니다.");
        require("RefundRequested".equals(event.path("eventType").asText()), "eventType이 다릅니다.");
        require(
                event.path("schemaVersion").isInt() && event.path("schemaVersion").intValue() == 1,
                "schemaVersion이 다릅니다.");
        require("commercecore-service".equals(event.path("source").asText()), "source가 다릅니다.");
        require(isUuid(event.path("eventId")), "eventId가 UUID가 아닙니다.");

        JsonNode payload = event.path("payload");
        require(payload.isObject(), "payload가 객체가 아닙니다.");
        payload.fieldNames()
                .forEachRemaining(
                        f ->
                                require(
                                        REQUIRED.contains(f) || PAYMENT_ID.equals(f),
                                        "모르는 payload 필드: " + f));
        REQUIRED.forEach(f -> require(payload.has(f), "필수 payload 필드가 없습니다: " + f));

        String orderRef = payload.path("orderRef").asText();
        require(
                payload.path("orderRef").isTextual() && ORDER_REF.matcher(orderRef).matches(),
                "orderRef 형식이 다릅니다.");
        require(
                orderRef.equals(key) && orderRef.equals(event.path("aggregateId").asText()),
                "키·aggregateId·orderRef가 다릅니다.");
        require(
                payload.path("refundRequestId").isTextual()
                        && REFUND_REQUEST_ID
                                .matcher(payload.path("refundRequestId").asText())
                                .matches(),
                "refundRequestId 형식이 다릅니다.");
        String purpose = payload.path("purpose").asText();
        String reason = payload.path("reason").asText();
        require(PURPOSES.contains(purpose), "purpose가 다릅니다.");
        require(REASONS.contains(reason), "reason이 다릅니다.");
        require(
                !purpose.equals("USER_REFUND") || reason.equals("CUSTOMER_REQUEST"),
                "고객 환불의 reason은 CUSTOMER_REQUEST입니다.");
        require(
                !purpose.equals("SYSTEM_COMPENSATION") || !reason.equals("CUSTOMER_REQUEST"),
                "시스템 보상의 reason은 CUSTOMER_REQUEST일 수 없습니다.");
        require("KRW".equals(payload.path("currency").asText()), "currency가 KRW가 아닙니다.");
        require(isTimestamp(payload.path("requestedAt")), "requestedAt이 시각이 아닙니다.");
        require(isMoney(payload.path("amount")), "amount가 0 이상 정수가 아닙니다.");
        require(
                !payload.has(PAYMENT_ID) || isPositiveId(payload.path(PAYMENT_ID)),
                "paymentId가 양의 정수가 아닙니다.");
        requireItems(payload.path("items"), payload.path("amount").longValue());
        return payload;
    }

    /**
     * 정산에 쓰는 판매자와 판매자별 금액, 그 합계만 본다. 판매자는 모든 항목이 {@code sellerId}로 오거나, 이전 형식처럼 모두 {@code
     * sellerOrderNumber}로 온다. {@code orderItems}는 Payment가 쓰지 않아 읽지 않는다. 0원 항목은 정상이다.
     */
    private static void requireItems(JsonNode items, long amount) {
        require(items.isArray() && !items.isEmpty() && items.size() <= 100, "items 개수가 다릅니다.");
        boolean usesSellerId = items.get(0).has("sellerId");
        String sellerField = usesSellerId ? "sellerId" : "sellerOrderNumber";
        String otherField = usesSellerId ? "sellerOrderNumber" : "sellerId";
        Set<String> sellers = new HashSet<>();
        long total = 0;
        for (JsonNode seller : items) {
            require(!seller.has(otherField), "sellerId와 sellerOrderNumber를 섞을 수 없습니다.");
            JsonNode identifier = seller.path(sellerField);
            require(
                    usesSellerId ? isSellerId(identifier) : isSellerOrderNumber(identifier),
                    sellerField + " 형식이 다릅니다.");
            require(sellers.add(identifier.textValue()), sellerField + "가 중복됩니다.");
            require(isMoney(seller.path("amount")), "판매자 항목 금액이 다릅니다.");
            total = add(total, seller.path("amount").longValue());
        }
        require(total == amount, "요청 금액과 판매자 합계가 다릅니다.");
    }

    private static long add(long left, long right) {
        try {
            return Math.addExact(left, right);
        } catch (ArithmeticException e) {
            throw new InvalidRefundRequestException("금액 합계가 범위를 넘습니다.", e);
        }
    }

    private static boolean isTimestamp(JsonNode node) {
        try {
            return node.isTextual() && Instant.parse(node.asText()) != null;
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    private static boolean isMoney(JsonNode node) {
        return node.isIntegralNumber() && node.canConvertToLong() && node.longValue() >= 0;
    }

    private static boolean isPositiveId(JsonNode node) {
        return node.isIntegralNumber() && node.canConvertToLong() && node.longValue() >= 1;
    }

    private static boolean hasExactly(JsonNode node, Set<String> fields) {
        if (!node.isObject() || node.size() != fields.size()) {
            return false;
        }
        for (String field : fields) {
            if (!node.has(field)) {
                return false;
            }
        }
        return true;
    }

    /** 저장된 판매자 ID와 문자열로 비교하므로 소문자 UUID만 받는다. */
    private static boolean isSellerId(JsonNode node) {
        return isUuid(node) && node.textValue().equals(node.textValue().toLowerCase(Locale.ROOT));
    }

    private static boolean isSellerOrderNumber(JsonNode node) {
        return node.isTextual() && !node.textValue().isEmpty() && node.textValue().length() <= 64;
    }

    private static boolean isUuid(JsonNode node) {
        try {
            return node.isTextual()
                    && UUID.fromString(node.asText()).toString().equalsIgnoreCase(node.asText());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new InvalidRefundRequestException(message);
        }
    }
}
