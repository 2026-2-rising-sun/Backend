package com.shoppinglive.live.analytics.event;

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
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;

/** CommerceCore 결과 소비자와 같은 실패 규칙을 쓴다. DB 장애는 복구까지 재시도하고 처리할 수 없는 메시지는 DLT 로 보낸다. */
@Configuration(proxyBeanMethods = false)
@EnableKafka
public class PaymentAttributionConsumerConfiguration {
    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String>
            paymentAttributionListenerContainerFactory(
                    KafkaProperties properties,
                    @Qualifier("outboxKafkaTemplate") KafkaTemplate<String, String> kafka) {
        Map<String, Object> config = new HashMap<>(properties.buildConsumerProperties(null));
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        // 소비 위치가 없을 때(첫 배포·group 변경) 보존 중인 결제도 읽는다. 귀속 저장이 멱등이라 다시 읽어도 결과가 같다.
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        var factory = new ConcurrentKafkaListenerContainerFactory<String, String>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(config));
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        factory.setCommonErrorHandler(
                ConsumerErrorHandlers.deadLettering(kafka, ".live.dlt", Duration.ofSeconds(1)));
        return factory;
    }
}
