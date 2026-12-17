package com.shoppinglive.commercecore.refund.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.shoppinglive.commercecore.refund.dto.RefundPaymentResult;
import com.shoppinglive.commercecore.refund.entity.RefundStatus;
import com.shoppinglive.commercecore.refund.exception.RefundConflictException;
import com.shoppinglive.commercecore.refund.service.RefundService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(
        classes = RefundResultKafkaTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EmbeddedKafka(
        partitions = 1,
        topics = {RefundResultKafkaTest.TOPIC, RefundResultKafkaTest.DLT},
        bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@DirtiesContext
class RefundResultKafkaTest {
    static final String TOPIC = "payment.refund.results.v1";
    static final String DLT = "payment.refund.results.v1.commercecore.dlt";
    private static final String ORDER_NUMBER = "PG-22222222-2222-4222-8222-222222222222";

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({KafkaAutoConfiguration.class, JacksonAutoConfiguration.class})
    @Import({RefundConsumerConfiguration.class, RefundResultListener.class})
    static class Config {
        @Bean
        KafkaTemplate<String, String> outboxKafkaTemplate(EmbeddedKafkaBroker broker) {
            return new KafkaTemplate<>(
                    new DefaultKafkaProducerFactory<>(
                            KafkaTestUtils.producerProps(broker),
                            new StringSerializer(),
                            new StringSerializer()));
        }
    }

    @Autowired KafkaTemplate<String, String> kafkaTemplate;
    @Autowired EmbeddedKafkaBroker broker;
    @MockitoBean RefundService refundService;

    @Test
    @DisplayName("고객 환불의 성공과 실패만 반영하고 보상과 이전 Core의 결과는 건너뛴다")
    void appliesOnlyCustomerRefundResults() throws Exception {
        send(ORDER_NUMBER, result("comp-" + ORDER_NUMBER, "SUCCEEDED", 3334));
        send(ORDER_NUMBER, result("late-" + ORDER_NUMBER, "NO_CHARGE", 0));
        send(ORDER_NUMBER, result(UUID.randomUUID().toString(), "SUCCEEDED", 3334));
        send(ORDER_NUMBER, result(requestId(51), "SUCCEEDED", 3334));
        send(ORDER_NUMBER, result(requestId(52), "FAILED", 0));

        verify(refundService, timeout(15_000))
                .applyPaymentResult(
                        new RefundPaymentResult(51, ORDER_NUMBER, RefundStatus.SUCCEEDED, 3334));
        verify(refundService, timeout(15_000))
                .applyPaymentResult(
                        new RefundPaymentResult(52, ORDER_NUMBER, RefundStatus.FAILED, 0));
        verify(refundService, times(2)).applyPaymentResult(any());
    }

    @Test
    @DisplayName("형식이 다르거나 저장된 요청과 맞지 않는 결과는 재시도 없이 DLT로 보내고 다음 결과를 처리한다")
    void sendsInvalidResultsToDeadLetterTopic() throws Exception {
        RefundPaymentResult conflict =
                new RefundPaymentResult(61, ORDER_NUMBER, RefundStatus.SUCCEEDED, 1);
        doThrow(new RefundConflictException("금액이 다릅니다."))
                .when(refundService)
                .applyPaymentResult(conflict);
        List<String> rejected =
                List.of(
                        "{broken",
                        result("refund-" + ORDER_NUMBER + "-x", "SUCCEEDED", 1),
                        result("refund-PG-other-62", "SUCCEEDED", 1),
                        result(requestId(63), "UNKNOWN", 0),
                        result(requestId(64), "SUCCEEDED", 1)
                                .replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
                        result(requestId(65), "SUCCEEDED", 1)
                                .replace("\"refundedAmount\":1", "\"refundedAmount\":null"),
                        result(requestId(61), "SUCCEEDED", 1));
        for (String value : rejected) {
            send(ORDER_NUMBER, value);
        }
        String otherKey = result(requestId(66), "SUCCEEDED", 1);
        send("PG-other", otherKey);
        send(ORDER_NUMBER, result(requestId(67), "SUCCEEDED", 1));

        verify(refundService, timeout(15_000))
                .applyPaymentResult(
                        new RefundPaymentResult(67, ORDER_NUMBER, RefundStatus.SUCCEEDED, 1));
        verify(refundService, times(1)).applyPaymentResult(conflict);
        List<String> expected = new ArrayList<>(rejected);
        expected.add(otherKey);
        assertThat(deadLetters(expected.size())).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("DB에 연결할 수 없으면 결과를 버리지 않고 복구될 때까지 다시 처리한다")
    void retriesDuringDatabaseOutage() throws Exception {
        RefundPaymentResult result =
                new RefundPaymentResult(71, ORDER_NUMBER, RefundStatus.SUCCEEDED, 3334);
        TransientDataAccessResourceException outage =
                new TransientDataAccessResourceException("DB 연결 실패");
        doThrow(outage, outage).doNothing().when(refundService).applyPaymentResult(result);
        send(ORDER_NUMBER, result(requestId(71), "SUCCEEDED", 3334));
        verify(refundService, timeout(15_000).times(3)).applyPaymentResult(result);
        verify(refundService, after(1_500).times(3)).applyPaymentResult(result);
    }

    private void send(String key, String value) throws Exception {
        kafkaTemplate.send(TOPIC, key, value).get();
    }

    private static String requestId(long id) {
        return new RefundRequestId(ORDER_NUMBER, id).value();
    }

    private static String result(String refundRequestId, String status, long refundedAmount) {
        return """
                {"eventId":"d1111111-1111-4111-8111-000000000001","eventType":"RefundResultRecorded",\
                "schemaVersion":1,"source":"payment-service","aggregateId":"%s",\
                "occurredAt":"2026-12-20T05:00:03Z","payload":{"refundRequestId":"%s","orderRef":"%s",\
                "executionId":"e1111111-1111-4111-8111-000000000001","resultVersion":1,"status":"%s",\
                "refundedAmount":%d,"resolvedAt":"2026-12-20T05:00:03Z","nextActionAt":null,"failureCode":null}}"""
                .formatted(ORDER_NUMBER, refundRequestId, ORDER_NUMBER, status, refundedAmount);
    }

    private List<String> deadLetters(int expectedCount) {
        Map<String, Object> properties =
                KafkaTestUtils.consumerProps("dlt-" + UUID.randomUUID(), "false", broker);
        properties.put("auto.offset.reset", "earliest");
        List<String> values = new ArrayList<>();
        try (Consumer<String, String> consumer =
                new DefaultKafkaConsumerFactory<>(
                                properties, new StringDeserializer(), new StringDeserializer())
                        .createConsumer()) {
            broker.consumeFromAnEmbeddedTopic(consumer, DLT);
            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (values.size() < expectedCount && System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record :
                        consumer.poll(Duration.ofMillis(200))) {
                    values.add(record.value());
                }
            }
        }
        return values;
    }
}
