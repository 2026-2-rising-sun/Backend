package com.shoppinglive.commercecore.order.event;

import com.shoppinglive.commercecore.order.repository.*;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.outbox.EventOutbox;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 주문 상태 저장과 같은 트랜잭션에서 알림에 필요한 사본을 기록한다. */
@Component
public class PaymentGroupEventPublisher {
    public static final String TOPIC = "commerce.payment-group.v1";
    private final PaymentGroupRepository groups;
    private final OrderJpaRepository orders;
    private final EventOutbox outbox;
    private final EntityManager entities;

    public PaymentGroupEventPublisher(
            PaymentGroupRepository groups,
            OrderJpaRepository orders,
            EntityManager entities,
            EventOutbox outbox) {
        this.groups = groups;
        this.orders = orders;
        this.entities = entities;
        this.outbox = outbox;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(String type, long groupId, Map<String, Object> details) {
        var group = groups.findById(groupId).orElseThrow();
        var items =
                orders.findByPaymentGroupIdOrderByIdAsc(groupId).stream()
                        .map(
                                order ->
                                        Map.<String, Object>of(
                                                "orderNumber",
                                                order.getOrderNumber(),
                                                "productName",
                                                order.getProductNameSnapshot(),
                                                "amount",
                                                order.getPayableAmount()))
                        .toList();
        String number = group.getGroupNumber();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("paymentGroupId", groupId);
        payload.put("groupNumber", number);
        payload.put("memberId", group.getMemberId());
        payload.put("currency", "KRW");
        payload.put("orderCount", items.size());
        payload.put("orders", items);
        payload.put("expiresAt", group.getExpiresAt());
        payload.putAll(details);
        outbox.append(
                TOPIC,
                EventEnvelope.create(
                        type, 1, "commercecore-service", number, Instant.now(), payload));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void refunded(long groupId, long requestId, long amount) {
        Long cumulative =
                ((Long)
                        entities.createNativeQuery(
                                        """
            SELECT COALESCE(SUM(refund_amount),0) FROM refund_request
             WHERE payment_group_id=:groupId AND status='SUCCESS'
            """,
                                        Long.class)
                                .setParameter("groupId", groupId)
                                .getSingleResult());
        publish(
                "RefundCompleted",
                groupId,
                Map.of(
                        "refundRequestId",
                        requestId,
                        "refundedAmount",
                        amount,
                        "cumulativeRefundAmount",
                        cumulative));
    }
}
