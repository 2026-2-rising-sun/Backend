package com.shoppinglive.live.observability;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.common.observability.BusinessTelemetry;
import com.shoppinglive.live.analytics.service.PaymentAttributionService.PaymentSucceeded;
import io.micrometer.core.instrument.Tags;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Catalog·Notification 과 같은 공통 소비 지표({@code shoppinglive.consumer}, {@code ...failures})를 붙인다. */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
@ConditionalOnProperty(name = "shoppinglive.observability.enabled", havingValue = "true")
public class ConsumerObservation {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final BusinessTelemetry telemetry;

    public ConsumerObservation(BusinessTelemetry telemetry) {
        this.telemetry = telemetry;
    }

    @Around(
            "execution(* com.shoppinglive.live.analytics.event.PaymentAttributionListener.consume(..)) && args(record)")
    public Object delivery(ProceedingJoinPoint call, ConsumerRecord<String, String> record)
            throws Throwable {
        String previous = MDC.get("eventId");
        String eventId = "unavailable";
        try {
            eventId =
                    UUID.fromString(MAPPER.readTree(record.value()).path("eventId").asText())
                            .toString();
        } catch (Exception ignored) {
            /* 잘못된 메시지 판단과 재시도는 기존 listener에 맡긴다. */
        }
        MDC.put("eventId", eventId);
        try {
            return call.proceed();
        } catch (Throwable failure) {
            telemetry.failure(
                    "shoppinglive.consumer.failures",
                    Tags.of("result", "failed"),
                    Map.of(
                            "eventId",
                            eventId,
                            "topic",
                            record.topic(),
                            "partition",
                            record.partition(),
                            "offset",
                            record.offset()));
            throw failure;
        } finally {
            if (previous == null) MDC.remove("eventId");
            else MDC.put("eventId", previous);
        }
    }

    @Around(
            "execution(* com.shoppinglive.live.analytics.service.PaymentAttributionService.attribute(..)) && args(payment)")
    public Object consume(ProceedingJoinPoint call, PaymentSucceeded payment) throws Throwable {
        long started = System.nanoTime();
        Object recorded = call.proceed();
        telemetry.duration(
                "shoppinglive.consumer",
                Tags.of(
                        "result",
                        ((Number) recorded).intValue() > 0
                                ? "applied"
                                : "duplicate_or_unattributed"),
                Map.of("businessId", payment.groupNumber()),
                started);
        return recorded;
    }
}
