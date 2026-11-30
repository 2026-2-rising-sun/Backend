package com.shoppinglive.commercecore.sales.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.common.events.EventEnvelope;
import java.util.Map;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.springframework.boot.autoconfigure.kafka.DefaultKafkaProducerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.serializer.JsonSerializer;

@Configuration(proxyBeanMethods = false)
class SalesInfoProducerConfiguration {
    @Bean
    KafkaTemplate<String, EventEnvelope<SalesInfoSnapshot>> salesInfoKafkaTemplate(
            ProducerFactory<String, EventEnvelope<SalesInfoSnapshot>> factory) {
        return new KafkaTemplate<>(factory);
    }

    @Bean
    DefaultKafkaProducerFactoryCustomizer salesEventSerializer(ObjectMapper mapper) {
        return factory -> {
            factory.updateConfigs(
                    Map.of(
                            ProducerConfig.ACKS_CONFIG,
                            "all",
                            ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG,
                            true,
                            ProducerConfig.RETRIES_CONFIG,
                            3));
            configure(factory, mapper);
        };
    }

    private static <K, V> void configure(
            DefaultKafkaProducerFactory<K, V> factory, ObjectMapper mapper) {
        // Boot의 ISO-8601 시각 표현을 사용하고 서비스 전용 Java 타입 헤더는 제외한다.
        factory.setValueSerializer(new JsonSerializer<V>(mapper).noTypeInfo());
    }
}
