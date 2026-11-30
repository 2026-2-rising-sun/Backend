package com.shoppinglive.commercecore.observability;

import com.shoppinglive.common.outbox.OutboxProperties;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManager;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "shoppinglive.observability.enabled", havingValue = "true")
public class CommerceCoreObservabilityConfiguration {
    @Bean(initMethod = "start", destroyMethod = "close")
    PendingWorkMetrics pendingWorkMetrics(
            EntityManager entities, OutboxProperties outbox, MeterRegistry registry) {
        return new PendingWorkMetrics(entities, outbox.excludedTopics(), registry);
    }
}
