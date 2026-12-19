package com.shoppinglive.commercecore.coupon.claim;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.coupon.exception.CouponClaimUnavailableException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.common.KafkaException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * 접수 요청을 쿠폰 ID 키로 보낸다. 같은 쿠폰은 한 파티션에 모여 한 워커가 순서대로 발급하므로 쿠폰 행 잠금 경합이 없다.
 *
 * <p>브로커가 받았다고 답한 뒤에만 반환한다. 접수 경로에서 DB 쓰기를 빼려고 outbox를 거치지 않으므로, 확인을 받기 전에는 접수로 답하지 않는다.
 */
@Component
public class CouponClaimKafkaProducer {
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String topic;
    private final Duration sendTimeout;

    public CouponClaimKafkaProducer(
            @Qualifier("couponClaimKafkaTemplate") KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            @Value("${commercecore.coupon-claim.topic}") String topic,
            @Value("${commercecore.coupon-claim.send-timeout}") Duration sendTimeout) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.topic = topic;
        this.sendTimeout = sendTimeout;
    }

    /**
     * @throws CouponClaimUnavailableException 브로커 확인을 받지 못했다. 기다림이 끝난 뒤 producer가 늦게 보낼 수도 있어 드물게
     *     503 뒤에 발급될 수 있다. 회원이 다시 신청해도 워커가 회원당 한 장만 발급한다.
     */
    public void send(CouponClaimRequest request) {
        try {
            kafkaTemplate
                    .send(topic, request.couponId(), request.toJson(objectMapper))
                    .get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CouponClaimUnavailableException(request.couponId(), interrupted);
        } catch (ExecutionException
                | TimeoutException
                | KafkaException
                | org.springframework.kafka.KafkaException failure) {
            // 브로커 메타데이터를 받지 못하면 KafkaTemplate이 Spring KafkaException으로 감싸 바로 던진다.
            throw new CouponClaimUnavailableException(request.couponId(), failure);
        }
    }
}
