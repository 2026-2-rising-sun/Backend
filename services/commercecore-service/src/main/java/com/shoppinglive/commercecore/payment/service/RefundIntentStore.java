package com.shoppinglive.commercecore.payment.service;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import org.springframework.stereotype.Repository;

/** 보상 행은 완료 뒤에도 남아 승인 재개를 막는다. 호출자는 구매 guard와 그룹 잠금을 확보한다. */
@Repository
public class RefundIntentStore {
    private final EntityManager entities;

    public RefundIntentStore(EntityManager entities) {
        this.entities = entities;
    }

    public boolean fenced(long groupId) {
        return entities.createQuery(
                        "select count(i)>0 from CoreRefundIntent i where i.groupId=:id and i.purpose='SYSTEM_COMPENSATION'",
                        Boolean.class)
                .setParameter("id", groupId)
                .getSingleResult();
    }

    public Compensation compensation(long groupId) {
        return entities
                .createQuery(
                        "select i.id,i.status,i.outcome,i.completedAt from CoreRefundIntent i where i.groupId=:id and i.purpose='SYSTEM_COMPENSATION'",
                        Compensation.class)
                .setParameter("id", groupId)
                .getResultList()
                .stream()
                .findFirst()
                .orElse(null);
    }

    public record Compensation(
            String requestId, String status, String outcome, Instant completedAt) {}
}
