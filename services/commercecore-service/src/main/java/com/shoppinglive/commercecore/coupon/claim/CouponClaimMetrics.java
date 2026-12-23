package com.shoppinglive.commercecore.coupon.claim;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.ListOffsetsResult;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 비동기 접수의 미발급률과 적체를 보는 지표다. 미발급률은 큐가 빈 뒤 {@code (accepted − processed{result=issued}) ÷ accepted}로
 * 계산한다.
 *
 * <p>{@code couponId} 태그는 측정용이다. 쿠폰 수만큼 시계열이 늘어나므로 운영에 쓰려면 뺀다. 지표 기록이 실패해도 접수·발급 결과는 바뀌지 않게 한다.
 */
@Component
@Slf4j
public class CouponClaimMetrics {
    static final String ACCEPTED = "commercecore.coupon.claim.accepted";
    static final String REJECTED = "commercecore.coupon.claim.rejected";
    static final String PROCESSED = "commercecore.coupon.claim.processed";
    static final String WAIT = "commercecore.coupon.claim.wait";
    static final String BACKLOG = "commercecore.coupon.claim.backlog";
    private static final String MODE = "kafka";
    private static final Duration ADMIN_TIMEOUT = Duration.ofSeconds(1);

    /** 접수 단계에서 큐에 넣지 않은 이유. 소진({@code sold_out})은 수량 확인 단계에서 더한다. */
    public enum RejectReason {
        DUPLICATE,
        QUEUE_UNAVAILABLE
    }

    public enum Result {
        ISSUED,
        ALREADY_ISSUED,
        SOLD_OUT,
        ENDED,
        FAILED
    }

    private final MeterRegistry meterRegistry;
    private final KafkaAdmin kafkaAdmin;
    private final String topic;
    private final String groupId;
    private Admin admin;
    // 지표를 읽는 스레드가 브로커를 기다리지 않도록 예약 작업이 미리 계산해 둔다. 계산하지 못하면 NaN이다.
    private volatile double backlog = Double.NaN;

    public CouponClaimMetrics(
            MeterRegistry meterRegistry,
            KafkaAdmin kafkaAdmin,
            @Value("${commercecore.coupon-claim.topic}") String topic,
            @Value("${commercecore.coupon-claim.group-id}") String groupId) {
        this.meterRegistry = meterRegistry;
        this.kafkaAdmin = kafkaAdmin;
        this.topic = topic;
        this.groupId = groupId;
        Gauge.builder(BACKLOG, this, metrics -> metrics.backlog)
                .description("발급 처리기가 아직 커밋하지 않은 접수 메시지 수(consumer group lag). 앱마다 그룹 전체 값을 낸다.")
                .tags(Tags.of("mode", MODE, "type", "lag"))
                .register(meterRegistry);
    }

    public void accepted(String couponId) {
        safely(
                () ->
                        meterRegistry
                                .counter(ACCEPTED, "couponId", couponId, "mode", MODE)
                                .increment());
    }

    public void rejected(String couponId, RejectReason reason) {
        safely(
                () ->
                        meterRegistry
                                .counter(
                                        REJECTED,
                                        "couponId",
                                        couponId,
                                        "reason",
                                        tag(reason),
                                        "mode",
                                        MODE)
                                .increment());
    }

    /**
     * 발급 트랜잭션이 커밋된 뒤(또는 DLT로 보낸 뒤) 부른다.
     *
     * @param acceptedAt 접수 시각. 메시지를 읽지 못해 모르면 null이고 대기 시간을 기록하지 않는다.
     */
    public void processed(String couponId, Instant acceptedAt, Result result) {
        safely(
                () -> {
                    meterRegistry
                            .counter(
                                    PROCESSED,
                                    "couponId",
                                    couponId == null ? "unknown" : couponId,
                                    "result",
                                    tag(result),
                                    "mode",
                                    MODE)
                            .increment();
                    if (acceptedAt != null) {
                        meterRegistry
                                .timer(WAIT, "result", tag(result), "mode", MODE)
                                .record(Duration.between(acceptedAt, Instant.now()));
                    }
                });
    }

    /** 그룹이 커밋한 오프셋과 파티션 끝 오프셋의 차이를 더한다. 커밋 기록이 없는 파티션은 처음부터 읽으므로 0부터 센다. */
    @Scheduled(fixedDelayString = "${commercecore.coupon-claim.backlog-refresh:1s}")
    void refreshBacklog() {
        try {
            Admin client = admin();
            TopicDescription description =
                    client.describeTopics(List.of(topic))
                            .allTopicNames()
                            .get(ADMIN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
                            .get(topic);
            Map<TopicPartition, OffsetSpec> latest =
                    description.partitions().stream()
                            .collect(
                                    Collectors.toMap(
                                            partition ->
                                                    new TopicPartition(
                                                            topic, partition.partition()),
                                            partition -> OffsetSpec.latest()));
            Map<TopicPartition, ListOffsetsResult.ListOffsetsResultInfo> endOffsets =
                    client.listOffsets(latest)
                            .all()
                            .get(ADMIN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            Map<TopicPartition, OffsetAndMetadata> committed =
                    new HashMap<>(
                            client.listConsumerGroupOffsets(groupId)
                                    .partitionsToOffsetAndMetadata()
                                    .get(ADMIN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS));
            long lag = 0;
            for (var end : endOffsets.entrySet()) {
                OffsetAndMetadata position = committed.get(end.getKey());
                lag +=
                        Math.max(
                                0,
                                end.getValue().offset()
                                        - (position == null ? 0 : position.offset()));
            }
            backlog = lag;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            backlog = Double.NaN;
        } catch (Exception failure) {
            backlog = Double.NaN;
            log.debug("쿠폰 발급 적체 계산 실패 type={}", failure.getClass().getSimpleName());
        }
    }

    private synchronized Admin admin() {
        if (admin == null) {
            Map<String, Object> properties = new HashMap<>(kafkaAdmin.getConfigurationProperties());
            // 브로커가 없을 때 끝나지 않은 요청이 쌓이지 않게 예약 주기에 맞춰 짧게 둔다.
            properties.put(
                    AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, (int) ADMIN_TIMEOUT.toMillis());
            properties.put(
                    AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG,
                    (int) ADMIN_TIMEOUT.toMillis() * 2);
            admin = Admin.create(properties);
        }
        return admin;
    }

    @PreDestroy
    synchronized void close() {
        if (admin != null) {
            admin.close(Duration.ofSeconds(2));
        }
    }

    private static String tag(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static void safely(Runnable record) {
        try {
            record.run();
        } catch (RuntimeException failure) {
            log.warn("쿠폰 발급 지표 기록 실패 type={}", failure.getClass().getSimpleName());
        }
    }
}
