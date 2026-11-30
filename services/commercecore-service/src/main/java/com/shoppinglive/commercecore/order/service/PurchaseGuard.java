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
    private final TransactionTemplate lockRowTransaction;

    public PurchaseGuard(EntityManager entities, PlatformTransactionManager manager) {
        this.entities = entities;
        lockRowTransaction = new TransactionTemplate(manager);
        lockRowTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void ensureMemberLockRow(String memberId) {
        try {
            lockRowTransaction.executeWithoutResult(
                    s ->
                            entities.createQuery(
                                            "insert into MemberPurchaseGuard (memberId) values (:memberId) on conflict (memberId) do nothing")
                                    .setParameter("memberId", memberId)
                                    .executeUpdate());
        } catch (org.hibernate.exception.ConstraintViolationException concurrentInsert) {
            if (entities.find(MemberPurchaseGuard.class, memberId) == null) {
                throw concurrentInsert;
            }
        }
    }

    public void lock(String memberId) {
        if (entities.find(MemberPurchaseGuard.class, memberId, LockModeType.PESSIMISTIC_WRITE)
                == null) throw new IllegalStateException("회원 구매 잠금 행이 없습니다.");
    }

    public void requireNoActivePurchase(String memberId) {
        boolean hasActivePurchase =
                entities.createQuery(
                                "select count(o)>0 from Order o where o.memberId=:memberId and o.status in (PENDING_PAYMENT,PAYMENT_CONFIRMING)",
                                Boolean.class)
                        .setParameter("memberId", memberId)
                        .getSingleResult();
        if (hasActivePurchase) {
            throw new BusinessException(
                    ErrorCode.CONFLICT, "진행 중인 주문이 있습니다. 기존 주문을 결제하거나 취소해 주세요.");
        }
    }
}
