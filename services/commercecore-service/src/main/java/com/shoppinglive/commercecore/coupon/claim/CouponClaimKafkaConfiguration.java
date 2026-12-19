package com.shoppinglive.commercecore.coupon.claim;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.coupon.exception.CouponNotFoundException;
import com.shoppinglive.common.kafka.ConsumerErrorHandlers;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.RetryListener;

/**
 * 쿠폰 발급 접수 토픽과 송신·수신 설정. 토픽은 {@code spring.kafka.admin.auto-create}가 켜진 로컬에서만 앱이 만든다. Infra 로컬 토픽
 * 목록에 아직 없기 때문이다.
 */
@Configuration(proxyBeanMethods = false)
class CouponClaimKafkaConfiguration {
    static final String DLT_SUFFIX = ".dlt";
    private static final String DLT_RETENTION_MS = String.valueOf(Duration.ofDays(30).toMillis());

    @Bean
    NewTopic couponClaimRequestTopic(
            @Value("${commercecore.coupon-claim.topic}") String topic,
            @Value("${commercecore.coupon-claim.partitions}") int partitions) {
        return TopicBuilder.name(topic).partitions(partitions).build();
    }

    // 다른 DLT와 같이 30일 보관한다.
    @Bean
    NewTopic couponClaimDeadLetterTopic(
            @Value("${commercecore.coupon-claim.topic}") String topic,
            @Value("${commercecore.coupon-claim.partitions}") int partitions) {
        return TopicBuilder.name(topic + DLT_SUFFIX)
                .partitions(partitions)
                .config(TopicConfig.RETENTION_MS_CONFIG, DLT_RETENTION_MS)
                .build();
    }

    /**
     * 브로커 메타데이터를 못 받아도 송신 대기 시간을 넘겨 요청 스레드를 붙잡지 않게 {@code max.block.ms}를 맞춘다.
     *
     * <p>producer factory를 bean으로 노출하면 Boot 기본 factory가 만들어지지 않으므로 템플릿만 노출하고, 템플릿을 닫을 때 factory도
     * 닫는다.
     */
    @Bean
    KafkaTemplate<String, String> couponClaimKafkaTemplate(
            KafkaProperties kafkaProperties,
            @Value("${commercecore.coupon-claim.send-timeout}") Duration sendTimeout) {
        Map<String, Object> properties =
                new HashMap<>(kafkaProperties.buildProducerProperties(null));
        properties.put(ProducerConfig.ACKS_CONFIG, "all");
        properties.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        properties.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, sendTimeout.toMillis());
        DefaultKafkaProducerFactory<String, String> producerFactory =
                new DefaultKafkaProducerFactory<>(
                        properties, new StringSerializer(), new StringSerializer());
        return new KafkaTemplate<>(producerFactory) {
            @Override
            public void destroy() {
                super.destroy();
                producerFactory.destroy();
            }
        };
    }

    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> couponClaimListenerContainerFactory(
            KafkaProperties kafkaProperties,
            @Qualifier("outboxKafkaTemplate") KafkaTemplate<String, String> deadLetterTemplate,
            @Value("${commercecore.coupon-claim.retry-interval}") Duration retryInterval,
            CouponClaimMetrics couponClaimMetrics,
            CouponClaimGate couponClaimGate,
            ObjectMapper objectMapper) {
        Map<String, Object> consumerProperties =
                new HashMap<>(kafkaProperties.buildConsumerProperties(null));
        consumerProperties.put(
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumerProperties.put(
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumerProperties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        // 소비자가 그룹에 들어오기 전에 접수된 요청도 발급한다.
        consumerProperties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

        ConcurrentKafkaListenerContainerFactory<String, String> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(consumerProperties));
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL_IMMEDIATE);
        // 쿠폰은 삭제되지 않으므로 없는 쿠폰은 다시 해도 같다. 재시도 없이 DLT로 보낸다.
        DefaultErrorHandler errorHandler =
                ConsumerErrorHandlers.deadLettering(
                        deadLetterTemplate,
                        DLT_SUFFIX,
                        retryInterval,
                        CouponNotFoundException.class);
        // 수동 커밋이라 DLT로 보낸 메시지의 오프셋은 직접 커밋해야 한다. 안 하면 재시작 때 다시 처리하고 적체에도 남는다.
        errorHandler.setCommitRecovered(true);
        errorHandler.setRetryListeners(
                new RetryListener() {
                    @Override
                    public void failedDelivery(
                            ConsumerRecord<?, ?> record, Exception failure, int deliveryAttempt) {}

                    @Override
                    public void recovered(ConsumerRecord<?, ?> record, Exception failure) {
                        CouponClaimRequest request = readable(objectMapper, record);
                        // 재시도를 다 쓰고 DLT로 갔으므로 발급하지 못한 자리를 돌려준다.
                        if (request != null) {
                            couponClaimGate.release(request.couponId(), request.memberId());
                        }
                        couponClaimMetrics.processed(
                                request == null ? null : request.couponId(),
                                request == null ? null : request.acceptedAt(),
                                CouponClaimMetrics.Result.FAILED);
                    }
                });
        factory.setCommonErrorHandler(errorHandler);
        return factory;
    }

    // DLT로 간 메시지는 형식이 틀렸을 수 있으므로 못 읽으면 null이다. 대기 시간과 자리 되돌림을 건너뛴다.
    private static CouponClaimRequest readable(
            ObjectMapper objectMapper, ConsumerRecord<?, ?> record) {
        try {
            return CouponClaimRequest.fromJson(objectMapper, (String) record.value());
        } catch (Exception unreadable) {
            return null;
        }
    }
}
