package com.shoppinglive.commercecore.payment.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.Approved;
import com.shoppinglive.commercecore.payment.relay.PaymentRelayService;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.kafka.ContractViolationException;
import java.time.Instant;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PaymentResultConsumerTest {
    @ParameterizedTest
    @CsvSource({
        "OtherEvent,      1, payment-service, order-1, order-1, 지원하지 않는 결제 결과 이벤트입니다.",
        "PaymentApproved, 2, payment-service, order-1, order-1, Payment 결과 이벤트 봉투가 올바르지 않습니다.",
        "PaymentApproved, 1, other-service,   order-1, order-1, Payment 결과 이벤트 봉투가 올바르지 않습니다.",
        "PaymentApproved, 1, payment-service, order-2, order-2, Payment 결과 이벤트 봉투가 올바르지 않습니다.",
        "PaymentApproved, 1, payment-service, order-1, order-2, 승인 이벤트 키가 주문 참조와 다릅니다."
    })
    @DisplayName("결제 결과 유형이나 봉투 또는 Kafka 키가 다르면 승인을 반영하기 전에 거절한다")
    void rejectsInvalidApprovalBeforeApplyingIt(
            String type, int version, String source, String aggregateId, String key, String message)
            throws Exception {
        var mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        var relay = mock(PaymentRelayService.class);
        var consumer = new PaymentEventConsumerConfiguration.PaymentResultConsumer(mapper, relay);
        Instant approvedAt = Instant.parse("2026-01-01T00:00:00Z");
        var event =
                EventEnvelope.create(
                        type,
                        version,
                        source,
                        aggregateId,
                        approvedAt,
                        new Approved(7001, "order-1", 8000, approvedAt));
        var record =
                new ConsumerRecord<>(
                        "payment.execution.results.v1",
                        0,
                        0,
                        key,
                        mapper.writeValueAsString(event));

        assertThatThrownBy(() -> consumer.payment(record))
                .isInstanceOf(ContractViolationException.class)
                .hasMessage(message);
        verifyNoInteractions(relay);
    }
}
