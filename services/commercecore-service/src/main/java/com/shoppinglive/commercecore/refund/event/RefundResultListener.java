package com.shoppinglive.commercecore.refund.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.refund.dto.RefundPaymentResult;
import com.shoppinglive.commercecore.refund.entity.RefundStatus;
import com.shoppinglive.commercecore.refund.service.RefundService;
import com.shoppinglive.common.kafka.ContractViolationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Payment가 확정한 환불 결과 중 고객 환불만 반영한다. */
@Component
@RequiredArgsConstructor
@Slf4j
class RefundResultListener {
    private final RefundService refundService;
    private final ObjectMapper objectMapper;

    // 이전 Core와 함께 실행되는 동안 서로의 결과를 가져가지 않도록 이전과 다른 groupId를 쓴다.
    @KafkaListener(
            topics = "payment.refund.results.v1",
            groupId = "commercecore-refund-results-v2",
            containerFactory = "refundResultListenerContainerFactory")
    void receive(ConsumerRecord<String, String> record) throws JsonProcessingException {
        require(record.value() != null, "환불 결과 본문이 없습니다.");
        JsonNode event = objectMapper.readTree(record.value());
        JsonNode payload = event.path("payload");
        JsonNode refundRequestId = payload.path("refundRequestId");
        require(refundRequestId.isTextual(), "환불 요청 ID가 없습니다.");
        // 주문 만료 보상과 이전 Core의 환불 결과도 같은 토픽으로 온다.
        if (!RefundRequestId.isCustomerRefund(refundRequestId.textValue())) {
            return;
        }

        RefundRequestId requestId = RefundRequestId.parse(refundRequestId.textValue());
        String orderNumber = requestId.orderNumber();
        require(
                "RefundResultRecorded".equals(event.path("eventType").asText())
                        && event.path("schemaVersion").asInt() == 1
                        && "payment-service".equals(event.path("source").asText()),
                "환불 결과 이벤트 봉투가 다릅니다.");
        require(
                orderNumber.equals(record.key())
                        && orderNumber.equals(event.path("aggregateId").asText())
                        && orderNumber.equals(payload.path("orderRef").asText()),
                "환불 결과의 주문번호가 서로 다릅니다.");
        require(payload.path("refundedAmount").canConvertToExactIntegral(), "환불 금액이 정수가 아닙니다.");

        RefundStatus status = finalStatus(payload.path("status").asText());
        if (status == RefundStatus.FAILED) {
            log.warn(
                    "환불 실패. 환불 요청={}, 사유={}",
                    refundRequestId.textValue(),
                    payload.path("failureCode").asText());
        }
        refundService.applyPaymentResult(
                new RefundPaymentResult(
                        requestId.requestId(),
                        orderNumber,
                        status,
                        payload.path("refundedAmount").longValue()));
    }

    private static RefundStatus finalStatus(String status) {
        return switch (status) {
            case "SUCCEEDED" -> RefundStatus.SUCCEEDED;
            case "FAILED" -> RefundStatus.FAILED;
            default -> throw new ContractViolationException("확정된 환불 결과가 아닙니다.");
        };
    }

    private static void require(boolean valid, String message) {
        if (!valid) {
            throw new ContractViolationException(message);
        }
    }
}
