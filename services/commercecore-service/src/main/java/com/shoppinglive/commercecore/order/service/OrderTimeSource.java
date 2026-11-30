package com.shoppinglive.commercecore.order.service;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import org.springframework.stereotype.Component;

/** JVM 간 시계 차이와 행 잠금 대기 전의 트랜잭션 시각을 주문 기한 판정에 사용하지 않는다. */
@Component
public class OrderTimeSource {
    private final EntityManager entities;
    private final String query;

    public OrderTimeSource(EntityManager entities) {
        this.entities = entities;
        var dialect =
                entities.getEntityManagerFactory()
                        .unwrap(org.hibernate.engine.spi.SessionFactoryImplementor.class)
                        .getSqlStringGenerationContext()
                        .getDialect();
        if (dialect instanceof org.hibernate.dialect.PostgreSQLDialect) {
            query = "SELECT clock_timestamp()";
        } else {
            query = "SELECT CURRENT_TIMESTAMP";
        }
    }

    public Instant now() {
        return (Instant) entities.createNativeQuery(query, Instant.class).getSingleResult();
    }
}
