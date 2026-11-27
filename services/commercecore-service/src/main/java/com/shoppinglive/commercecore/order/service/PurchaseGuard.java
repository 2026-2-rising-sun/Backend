package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.entity.MemberPurchaseGuard;
import com.shoppinglive.common.core.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PurchaseGuard {
    private final EntityManager entities;
    private final TransactionTemplate independent;

    public PurchaseGuard(EntityManager entities, PlatformTransactionManager manager) {
        this.entities = entities;
        independent = new TransactionTemplate(manager);
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void ensure(String member) {
        try {
            independent.executeWithoutResult(
                    s ->
                            entities.createQuery(
                                            "insert into MemberPurchaseGuard (memberId) values (:member) on conflict (memberId) do nothing")
                                    .setParameter("member", member)
                                    .executeUpdate());
        } catch (org.hibernate.exception.ConstraintViolationException concurrentInsert) {
            if (entities.find(MemberPurchaseGuard.class, member) == null) {
                throw concurrentInsert;
            }
        }
    }

    public void lock(String member) {
        if (entities.find(MemberPurchaseGuard.class, member, LockModeType.PESSIMISTIC_WRITE)
                == null) throw new IllegalStateException("회원 구매 잠금 행이 없습니다.");
    }

    public void requireNoActive(String member) {
        boolean active =
                entities.createQuery(
                                "select count(o)>0 from Order o where o.memberId=:member and o.status in (PENDING_PAYMENT,PAYMENT_CONFIRMING)",
                                Boolean.class)
                        .setParameter("member", member)
                        .getSingleResult();
        if (active) {
            throw new BusinessException(
                    ErrorCode.CONFLICT, "진행 중인 주문이 있습니다. 기존 주문을 결제하거나 취소해 주세요.");
        }
    }
}
