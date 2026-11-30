package com.shoppinglive.commercecore.order.service;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.test.context.EmbeddedKafka;

/**
 * 실제 승인·환불 결과 소비자를 EmbeddedKafka와 PostgreSQL로 띄운 뒤, 두 소비자 그룹의 offset을 처음으로 되감아 같은 메시지를 다시 소비시킨다.
 * 되감기 전후의 주문 상태, 재고, 환불 intent, outbox 발행 수가 같아야 한다.
 */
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
class ResultConsumerRewindKafkaPostgresTest extends PaymentResultKafkaPostgresSupport {
    private static final String APPROVAL_GROUP = "commercecore-payment-results-v1";
    private static final String REFUND_GROUP = "commercecore-common-refund-results-v1";
    @Autowired KafkaListenerEndpointRegistry registry;

    @Test
    @DisplayName("결과 소비자 offset을 처음으로 되감아 다시 소비해도 주문·재고·환불 결과는 한 번만 반영된다")
    void rewindingResultConsumersDoesNotApplyTwice() throws Exception {
        String number = createOrderAtApprovalDeadline("rewind-relay");
        var props = consumerProperties("rewind-probe-");
        try (var consumer = new KafkaConsumer<String, String>(props)) {
            consumer.subscribe(List.of(REFUND_REQUEST_TOPIC));
            String approval = approvalEvent(number);
            clearInvocations(relay);
            sendTwice(APPROVAL_TOPIC, number, approval);
            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(
                            () -> {
                                verify(relay, atLeast(2)).applyPaymentApproval(any());
                                assertThat(countRefundIntents()).isEqualTo(1);
                                assertThat(countPublishedRefundRequested()).isEqualTo(1);
                            });

            var request = awaitRefundRequest(consumer, number);
            sendTwice(REFUND_TOPIC, number, successfulRefundEvent(number, request));
            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(
                            () ->
                                    assertThat(relay.state(MEMBER_A, number).refundStatus())
                                            .isEqualTo("COMPLETED"));

            var before = snapshot(number);
            assertThat(before.orderStatus()).isEqualTo("CANCELLED");
            assertThat(before.available()).isEqualTo(20);
            assertThat(before.reserved()).isZero();

            registry.getListenerContainers().forEach(MessageListenerContainer::stop);
            rewind(APPROVAL_GROUP, APPROVAL_TOPIC, props);
            rewind(REFUND_GROUP, REFUND_TOPIC, props);
            clearInvocations(relay);
            registry.getListenerContainers().forEach(MessageListenerContainer::start);

            await().atMost(Duration.ofSeconds(60))
                    .untilAsserted(
                            () -> {
                                verify(relay, atLeast(2)).applyPaymentApproval(any());
                                assertThat(caughtUp(APPROVAL_GROUP, APPROVAL_TOPIC)).isTrue();
                                assertThat(caughtUp(REFUND_GROUP, REFUND_TOPIC)).isTrue();
                            });

            assertThat(snapshot(number)).isEqualTo(before);
        }
    }

    private record Snapshot(
            String orderStatus,
            String refundStatus,
            long refundIntents,
            long publishedRefundRequested,
            int available,
            int reserved) {}

    private Snapshot snapshot(String number) {
        var state = relay.state(MEMBER_A, number);
        return new Snapshot(
                state.orderStatus(),
                state.refundStatus(),
                countRefundIntents(),
                countPublishedRefundRequested(),
                available(501),
                reserved(501));
    }

    private void rewind(String group, String topic, Map<String, Object> props) throws Exception {
        Map<TopicPartition, Long> begin;
        try (var consumer = new KafkaConsumer<String, String>(props)) {
            var partitions =
                    consumer.partitionsFor(topic).stream()
                            .map(p -> new TopicPartition(topic, p.partition()))
                            .toList();
            begin = consumer.beginningOffsets(partitions);
        }
        Map<TopicPartition, OffsetAndMetadata> target = new HashMap<>();
        begin.forEach((partition, offset) -> target.put(partition, new OffsetAndMetadata(offset)));
        try (var admin = admin()) {
            admin.alterConsumerGroupOffsets(group, target).all().get(20, TimeUnit.SECONDS);
        }
    }

    private boolean caughtUp(String group, String topic) throws Exception {
        try (var admin = admin()) {
            var committed =
                    admin.listConsumerGroupOffsets(group)
                            .partitionsToOffsetAndMetadata()
                            .get(20, TimeUnit.SECONDS);
            var ends =
                    admin.listOffsets(Map.of(new TopicPartition(topic, 0), OffsetSpec.latest()))
                            .all()
                            .get(20, TimeUnit.SECONDS);
            return ends.entrySet().stream()
                    .allMatch(
                            end -> {
                                var committedOffset = committed.get(end.getKey());
                                return committedOffset != null
                                        && committedOffset.offset() == end.getValue().offset();
                            });
        }
    }

    private AdminClient admin() {
        return AdminClient.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap));
    }
}
