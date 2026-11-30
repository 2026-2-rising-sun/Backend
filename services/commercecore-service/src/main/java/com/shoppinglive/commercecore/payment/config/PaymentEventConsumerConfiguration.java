package com.shoppinglive.commercecore.payment.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.Approved;
import com.shoppinglive.commercecore.payment.relay.PaymentRelayService;
import com.shoppinglive.commercecore.payment.service.KafkaRefundService;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.kafka.ConsumerErrorHandlers;
import com.shoppinglive.common.kafka.ContractViolationException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.annotation.*;
import org.springframework.kafka.annotation.*;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.*;

@Configuration(proxyBeanMethods = false)
@EnableKafka
public class PaymentEventConsumerConfiguration {
    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> paymentResultListenerContainerFactory(
            KafkaProperties properties,
            @Qualifier("outboxKafkaTemplate") KafkaTemplate<String, String> kafka) {
        Map<String, Object> config = new HashMap<>(properties.buildConsumerProperties(null));
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        var factory = new ConcurrentKafkaListenerContainerFactory<String, String>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(config));
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        // DB 장애는 복구될 때까지 재시도하고, 처리할 수 없는 메시지는 DLT로 보내 뒤의 메시지를 막지 않는다.
        factory.setCommonErrorHandler(
                ConsumerErrorHandlers.deadLettering(
                        kafka, ".commercecore.dlt", Duration.ofSeconds(1)));
        return factory;
    }

    @Bean
    CommonRefundResultConsumer commonRefundResultConsumer(
            KafkaRefundService service, ObjectMapper mapper) {
        return new CommonRefundResultConsumer(service, mapper);
    }

    public static class CommonRefundResultConsumer {
        private final KafkaRefundService service;
        private final ObjectMapper mapper;

        CommonRefundResultConsumer(KafkaRefundService service, ObjectMapper mapper) {
            this.service = service;
            this.mapper = mapper;
        }

        @KafkaListener(
                topics = "payment.refund.results.v1",
                groupId = "commercecore-common-refund-results-v1",
                containerFactory = "paymentResultListenerContainerFactory",
                autoStartup = "${commercecore.payment.results-enabled:true}")
        public void refund(ConsumerRecord<String, String> record) throws Exception {
            service.applyRefundResult(record.key(), mapper.readTree(record.value()));
        }
    }

    @Bean
    PaymentResultConsumer paymentResultConsumer(ObjectMapper mapper, PaymentRelayService relay) {
        return new PaymentResultConsumer(mapper, relay);
    }

    public static class PaymentResultConsumer {
        private final ObjectMapper mapper;
        private final PaymentRelayService relay;

        PaymentResultConsumer(ObjectMapper mapper, PaymentRelayService relay) {
            this.mapper = mapper;
            this.relay = relay;
        }

        @KafkaListener(
                topics = "payment.execution.results.v1",
                groupId = "commercecore-payment-results-v1",
                containerFactory = "paymentResultListenerContainerFactory",
                autoStartup = "${commercecore.payment.results-enabled:true}")
        public void payment(ConsumerRecord<String, String> record) throws JsonProcessingException {
            Approved approval = readApproval(record);
            relay.applyPaymentApproval(approval);
        }

        private Approved readApproval(ConsumerRecord<String, String> record)
                throws JsonProcessingException {
            String json = record.value();
            if (!"PaymentApproved".equals(mapper.readTree(json).path("eventType").asText())) {
                throw new ContractViolationException("지원하지 않는 결제 결과 이벤트입니다.");
            }
            EventEnvelope<Approved> event = mapper.readValue(json, new TypeReference<>() {});
            String orderRef = event.payload().orderRef();
            if (!"PaymentApproved".equals(event.eventType())
                    || event.schemaVersion() != 1
                    || !"payment-service".equals(event.source())
                    || !event.aggregateId().equals(orderRef)) {
                throw new ContractViolationException("Payment 결과 이벤트 봉투가 올바르지 않습니다.");
            }
            if (!event.aggregateId().equals(record.key())) {
                throw new ContractViolationException("승인 이벤트 키가 주문 참조와 다릅니다.");
            }
            return event.payload();
        }
    }
}
