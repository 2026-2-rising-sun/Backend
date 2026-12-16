package com.shoppinglive.payment.refund.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.payment.refund.entity.RefundStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 환불 확정 결과 이벤트. 계약 원본은 {@code contracts/events/payment-refund-results.yaml}.
 *
 * <p>payload는 요청을 가리키는 {@code refundRequestId}·{@code orderRef}와 Payment 필드 7개다. {@code paymentId}는
 * 요청에 있을 때만 넣는다. 요청 원문은 싣지 않는다. Core가 {@code refundRequestId}로 보관한 요청을 찾아 대상·수량·금액을 반영한다(#500).
 */
public final class RefundResultRecorded {
    public static final String TOPIC = "payment.refund.results.v1";
    public static final String EVENT_TYPE = "RefundResultRecorded";

    private RefundResultRecorded() {}

    /** 돈을 움직이지 않은 첫 결과(resultVersion 1). */
    public static ObjectNode failed(
            JsonNode request, UUID executionId, String failureCode, Instant resolvedAt) {
        return result(request, executionId, 1, RefundStatus.FAILED, 0, resolvedAt, failureCode);
    }

    /** 요청에서는 식별 필드만 옮긴다. nextActionAt은 확정 결과라 항상 null이다. */
    public static ObjectNode result(
            JsonNode request,
            UUID executionId,
            int resultVersion,
            RefundStatus status,
            long refundedAmount,
            Instant resolvedAt,
            String failureCode) {
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        for (String field : List.of("refundRequestId", "orderRef", "paymentId")) {
            if (request.has(field)) {
                result.set(field, request.get(field));
            }
        }
        result.put("executionId", executionId.toString());
        result.put("resultVersion", resultVersion);
        result.put("status", status.name());
        result.put("refundedAmount", refundedAmount);
        result.put("resolvedAt", resolvedAt.toString());
        result.putNull("nextActionAt");
        if (failureCode == null) {
            result.putNull("failureCode");
        } else {
            result.put("failureCode", failureCode);
        }
        return result;
    }

    /** Kafka 키(aggregateId)는 orderRef다. */
    public static EventEnvelope<JsonNode> envelope(JsonNode result, Instant occurredAt) {
        return EventEnvelope.create(
                EVENT_TYPE,
                1,
                "payment-service",
                result.get("orderRef").asText(),
                occurredAt,
                result);
    }
}
