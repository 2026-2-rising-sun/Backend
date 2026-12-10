package com.shoppinglive.commercecore.order.service;

import static com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shoppinglive.commercecore.order.dto.CreateOrderSheetRequest;
import com.shoppinglive.commercecore.payment.relay.*;
import com.shoppinglive.common.events.EventEnvelope;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.*;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.*;

abstract class PaymentResultKafkaPostgresSupport extends OrderSheetPostgresSupport {
    static final String APPROVAL_TOPIC = "payment.execution.results.v1";
    static final String REFUND_TOPIC = "payment.refund.results.v1";
    static final String REFUND_REQUEST_TOPIC = "commerce.refund.requests.v1";

    @Autowired
    @Qualifier("outboxKafkaTemplate")
    KafkaTemplate<String, String> kafka;

    @Autowired PaymentRelayDispatcher relayDispatcher;
    @MockitoSpyBean PaymentRelayService relay;
    @MockitoSpyBean OrderTimeSource time;
    @MockitoBean PaymentRelayClient remote;
    @Autowired ObjectMapper mapper;

    @Value("${spring.kafka.bootstrap-servers}")
    String bootstrap;

    String createOrderAtApprovalDeadline(String requestKey) {
        when(remote.create(any()))
                .thenAnswer(
                        i -> {
                            Create request = i.getArgument(0);
                            return new Reply<>(
                                    201,
                                    true,
                                    new Created(
                                            7001L,
                                            "CREATED",
                                            request.orderRef() + "-1",
                                            "TOSS",
                                            request.amount(),
                                            request.expiresAt()),
                                    null,
                                    null);
                        });
        var created =
                relay.create(
                        MEMBER_A,
                        requestKey,
                        new RelayOrderRequest(
                                List.of(new CreateOrderSheetRequest.Item(501L, 2)),
                                null,
                                "구매자",
                                "01012345678",
                                8000L,
                                null,
                                null));
        String number = created.number();
        relayDispatcher.dispatch(relay.prepare(MEMBER_A, number));
        relay.acceptApproval(
                MEMBER_A, number, "approval", new Approval(MEMBER_A, "key", number + "-1", 8000));
        doReturn(
                        groups.findByGroupNumberAndMemberId(number, MEMBER_A)
                                .orElseThrow()
                                .getProcessingExpiresAt())
                .when(time)
                .now();
        return number;
    }

    Map<String, Object> consumerProperties(String probeGroupPrefix) {
        return Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                bootstrap,
                ConsumerConfig.GROUP_ID_CONFIG,
                probeGroupPrefix + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest",
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                false,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class);
    }

    JsonNode awaitRefundRequest(KafkaConsumer<String, String> consumer, String orderNumber)
            throws JsonProcessingException {
        ConsumerRecord<String, String> matchingRequest = null;
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (matchingRequest == null && System.nanoTime() < deadline) {
            for (var record : consumer.poll(Duration.ofMillis(200))) {
                if (orderNumber.equals(record.key())) matchingRequest = record;
            }
        }
        assertThat(matchingRequest).as("주문 %s의 환불 요청", orderNumber).isNotNull();
        return mapper.readTree(matchingRequest.value());
    }

    String approvalEvent(String orderNumber) throws JsonProcessingException {
        var approved =
                EventEnvelope.create(
                        "PaymentApproved",
                        1,
                        "payment-service",
                        orderNumber,
                        Instant.now(),
                        new Approved(7001, orderNumber, 8000, Instant.now()));
        return mapper.writeValueAsString(approved);
    }

    String successfulRefundEvent(String orderNumber, JsonNode request)
            throws JsonProcessingException {
        ObjectNode result = (ObjectNode) request.path("payload").deepCopy();
        result.retain("refundRequestId", "orderRef", "paymentId");
        result.put("executionId", UUID.randomUUID().toString())
                .put("resultVersion", 1)
                .put("status", "SUCCEEDED")
                .put("refundedAmount", 8000)
                .put("resolvedAt", Instant.now().toString())
                .putNull("nextActionAt")
                .putNull("failureCode");
        return mapper.writeValueAsString(
                EventEnvelope.create(
                        "RefundResultRecorded",
                        1,
                        "payment-service",
                        orderNumber,
                        Instant.now(),
                        result));
    }

    void sendTwice(String topic, String orderNumber, String event) throws Exception {
        kafka.send(topic, orderNumber, event).get(10, TimeUnit.SECONDS);
        kafka.send(topic, orderNumber, event).get(10, TimeUnit.SECONDS);
    }

    long countRefundIntents() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM core_refund_intent WHERE purpose='SYSTEM_COMPENSATION'",
                Long.class);
    }

    long countPublishedRefundRequested() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_outbox WHERE event_type='RefundRequested' AND published_at IS NOT NULL",
                Long.class);
    }
}
