package com.shoppinglive.commercecore.order.event;

import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.repository.*;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.outbox.EventOutbox;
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

    public PaymentGroupEventPublisher(
            PaymentGroupRepository groups, OrderJpaRepository orders, EventOutbox outbox) {
        this.groups = groups;
        this.orders = orders;
        this.outbox = outbox;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(String type, long groupId, Map<String, Object> details) {
        var group = groups.findById(groupId).orElseThrow();
        var items =
                orders.findByPaymentGroupIdOrderByIdAsc(groupId).stream()
                        .map(PaymentGroupEventPublisher::item)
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
        // 쿠폰 ID·할인액은 지표 분석용 선택 필드다. 쿠폰이 없으면 null·0이다.
        payload.put("couponId", group.getCouponId());
        payload.put("discountAmount", group.getDiscountAmount());
        payload.putAll(details);
        outbox.append(
                TOPIC,
                EventEnvelope.create(
                        type, 1, "commercecore-service", number, Instant.now(), payload));
    }

    private static Map<String, Object> item(Order order) {
        // 상품 ID·수량은 지표 분석용 선택 필드다. 상품 ID는 사본이 없던 이전 주문에서 null일 수 있어 Map.of 를 쓰지 않는다.
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("orderNumber", order.getOrderNumber());
        item.put("productName", order.getProductNameSnapshot());
        item.put("amount", order.getPayableAmount());
        item.put("productId", order.getProductIdSnapshot());
        item.put("quantity", order.getQuantity());
        return item;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void refunded(long groupId, long requestId, long amount, long cumulative) {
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
