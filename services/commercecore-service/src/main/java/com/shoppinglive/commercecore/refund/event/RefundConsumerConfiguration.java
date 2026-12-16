package com.shoppinglive.commercecore.refund.event;

import com.shoppinglive.commercecore.refund.exception.RefundConflictException;
import com.shoppinglive.common.kafka.ConsumerErrorHandlers;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;

@Configuration(proxyBeanMethods = false)
class RefundConsumerConfiguration {
    private static final String DLT_SUFFIX = ".commercecore.dlt";
    private static final Duration RETRY_INTERVAL = Duration.ofSeconds(1);

    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> refundResultListenerContainerFactory(
            KafkaProperties kafkaProperties,
            @Qualifier("outboxKafkaTemplate") KafkaTemplate<String, String> kafkaTemplate) {
        Map<String, Object> consumerProperties =
                new HashMap<>(kafkaProperties.buildConsumerProperties(null));
        consumerProperties.put(
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumerProperties.put(
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumerProperties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        // 처음 배포할 때 수신을 시작하기 전에 도착한 결과도 놓치지 않는다.
        consumerProperties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

        ConcurrentKafkaListenerContainerFactory<String, String> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(consumerProperties));
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        // 저장된 요청과 맞지 않는 결과는 다시 처리해도 같으므로 재시도하지 않는다.
        factory.setCommonErrorHandler(
                ConsumerErrorHandlers.deadLettering(
                        kafkaTemplate, DLT_SUFFIX, RETRY_INTERVAL, RefundConflictException.class));
        return factory;
    }
}
