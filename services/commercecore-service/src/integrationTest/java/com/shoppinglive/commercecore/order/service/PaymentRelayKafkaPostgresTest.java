package com.shoppinglive.commercecore.order.service;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.consumer.*;
import org.junit.jupiter.api.*;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.context.EmbeddedKafka;

@SpringBootTest(
        properties = {
            "commerce.commission-rate=0.1250",
            "commercecore.payment-relay.recovery-enabled=false",
            "commercecore.payment.results-enabled=true",
            "shoppinglive.outbox.relay.enabled=true"
        })
@AutoConfigureMockMvc
@EmbeddedKafka(
        partitions = 1,
        topics = {
            "payment.execution.results.v1",
            "payment.refund.results.v1",
            "commerce.refund.requests.v1",
            "commerce.payment-group.v1",
            "commerce.sales-info.v1"
        })
class PaymentRelayKafkaPostgresTest extends PaymentResultKafkaPostgresSupport {
    @Test
    @DisplayName("승인이 기한에 두 번 도착해도 보상 요청은 한 건이고, 결과를 받기 전에 해제한 재고는 중복 결과에도 그대로다")
    void approvedAndRefundEventsUseRealKafkaAndPostgres() throws Exception {
        String number = createOrderAtApprovalDeadline("kafka-relay");
        try (var consumer =
                new KafkaConsumer<String, String>(consumerProperties("relay-refund-probe-"))) {
            consumer.subscribe(List.of(REFUND_REQUEST_TOPIC));
            String approval = approvalEvent(number);
            clearInvocations(relay);
            sendTwice(APPROVAL_TOPIC, number, approval);
            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(
                            () -> {
                                verify(relay, times(2)).applyPaymentApproval(any());
                                assertThat(countRefundIntents()).isEqualTo(1);
                                assertThat(countPublishedRefundRequested()).isEqualTo(1);
                            });
            assertThat(available(501)).isEqualTo(20);
            assertThat(reserved(501)).isZero();
            var request = awaitRefundRequest(consumer, number);
            assertThat(request.path("eventType").asText()).isEqualTo("RefundRequested");
            assertThat(request.path("payload").path("refundRequestId").asText())
                    .matches("[0-9a-f-]{36}");
            assertThat(request.path("payload").path("reason").asText())
                    .isEqualTo("APPROVAL_UNKNOWN");
            sendTwice(REFUND_TOPIC, number, successfulRefundEvent(number, request));
            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(
                            () ->
                                    assertThat(relay.state(MEMBER_A, number).refundStatus())
                                            .isEqualTo("COMPLETED"));
            assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("CANCELLED");
            assertThat(available(501)).isEqualTo(20);
            assertThat(reserved(501)).isZero();
        }
    }
}
