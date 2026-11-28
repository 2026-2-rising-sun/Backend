package com.shoppinglive.commercecore.observability;

import io.micrometer.core.instrument.*;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.*;

/** 스크레이프마다 DB를 읽지 않는다. 실패 시 0으로 숨기지 않고 NaN·갱신 시각을 노출한다. */
public class PendingWorkMetrics implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(PendingWorkMetrics.class);
    private final EntityManager entities;
    private final List<String> excludedTopics;

    private record Pending(Long count, Instant oldest, Instant sampledAt) {
        double ageSeconds() {
            if (oldest == null) return 0;
            Duration age = Duration.between(oldest, sampledAt);
            return Math.max(0, age.getSeconds() + age.getNano() / 1_000_000_000d);
        }
    }

    private final AtomicReference<Pending> refunds = new AtomicReference<>();
    private final AtomicReference<Pending> outbox = new AtomicReference<>();
    private final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().daemon().name("observability-db").factory());
    private volatile double sampledAt = Double.NaN;
    private final Counter failures;

    public PendingWorkMetrics(
            EntityManager entities, List<String> excludedTopics, MeterRegistry registry) {
        this.entities = entities;
        this.excludedTopics = List.copyOf(excludedTopics);
        failures = registry.counter("shoppinglive.pending.query.failures");
        registerGauges(registry, "refund", refunds);
        registerGauges(registry, "outbox", outbox);
        Gauge.builder("shoppinglive.pending.sample.timestamp.seconds", this, v -> v.sampledAt)
                .register(registry);
    }

    private static void registerGauges(
            MeterRegistry registry, String kind, AtomicReference<Pending> sample) {
        Gauge.builder(
                        "shoppinglive.pending.count",
                        sample,
                        ref -> {
                            Pending value = ref.get();
                            if (value == null) {
                                return Double.NaN;
                            }
                            return value.count();
                        })
                .tag("kind", kind)
                .register(registry);
        Gauge.builder(
                        "shoppinglive.pending.oldest.seconds",
                        sample,
                        ref -> {
                            Pending value = ref.get();
                            if (value == null) {
                                return Double.NaN;
                            }
                            return value.ageSeconds();
                        })
                .tag("kind", kind)
                .register(registry);
    }

    public void start() {
        worker.scheduleWithFixedDelay(this::sample, 5, 30, TimeUnit.SECONDS);
    }

    public synchronized void sample() {
        try {
            var pendingRefunds =
                    entities.createQuery(
                                    """
                            select count(*), min(r.createdAt), instant from RefundRequest r
                            where r.status in (PROCESSING, UNKNOWN)
                            """,
                                    Pending.class)
                            .setHint("jakarta.persistence.query.timeout", 2000)
                            .getSingleResult();
            String pendingOutboxJpql =
                    """
                    select count(*), min(m.createdAt), instant from OutboxMessage m
                    where m.publishedAt is null
                    """;
            if (!excludedTopics.isEmpty()) {
                pendingOutboxJpql += "and m.topic not in :excluded";
            }
            var pendingOutboxQuery = entities.createQuery(pendingOutboxJpql, Pending.class);
            if (!excludedTopics.isEmpty()) {
                pendingOutboxQuery.setParameter("excluded", excludedTopics);
            }
            var pendingMessages =
                    pendingOutboxQuery
                            .setHint("jakarta.persistence.query.timeout", 2000)
                            .getSingleResult();
            refunds.set(pendingRefunds);
            outbox.set(pendingMessages);
            sampledAt = Instant.now().getEpochSecond();
        } catch (RuntimeException failure) {
            refunds.set(null);
            outbox.set(null);
            failures.increment();
            log.warn("미해결 업무 집계 실패 type={}", failure.getClass().getSimpleName());
        }
    }

    @Override
    public void close() {
        worker.shutdownNow();
    }
}
