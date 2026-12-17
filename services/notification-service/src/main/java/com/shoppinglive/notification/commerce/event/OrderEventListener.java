package com.shoppinglive.notification.commerce.event;

import static com.shoppinglive.notification.commerce.event.CommerceEvent.invalid;
import static com.shoppinglive.notification.commerce.event.CommerceEvent.limited;
import static com.shoppinglive.notification.commerce.event.CommerceEvent.money;
import static com.shoppinglive.notification.commerce.event.CommerceEvent.number;
import static com.shoppinglive.notification.commerce.event.CommerceEvent.optionalText;
import static com.shoppinglive.notification.commerce.event.CommerceEvent.text;

import com.fasterxml.jackson.databind.JsonNode;
import com.shoppinglive.notification.inbox.entity.NotificationLinkType;
import com.shoppinglive.notification.inbox.repository.NewNotification;
import com.shoppinglive.notification.inbox.repository.NotificationWriteRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** 결제와 환불 결과를 구매자에게 알린다. 결제를 시작한 이벤트는 쓰지 않는다. */
@Component
public class OrderEventListener {
    private static final Set<String> USED_EVENT_TYPES =
            Set.of("OrderPaid", "OrderPaymentDeclined", "OrderExpired", "OrderRefunded");
    private static final int PRODUCT_NAME_LENGTH = 120;
    private static final int REASON_LENGTH = 200;

    private final NotificationWriteRepository notifications;

    public OrderEventListener(NotificationWriteRepository notifications) {
        this.notifications = notifications;
    }

    @KafkaListener(topics = "commerce.orders.v1")
    public void consume(ConsumerRecord<String, String> record) {
        CommerceEvent.parse(record, USED_EVENT_TYPES)
                .ifPresent(
                        event ->
                                notifications.createAll(
                                        toNotification(event), List.of(event.memberId())));
    }

    private static NewNotification toNotification(CommerceEvent event) {
        return switch (event.eventType()) {
            case "OrderPaid" -> paid(event);
            case "OrderPaymentDeclined" -> declined(event);
            case "OrderExpired" ->
                    orderNotification(event, "주문이 자동 취소되었습니다", "제한 시간 안에 결제가 확인되지 않았습니다.");
            case "OrderRefunded" -> refunded(event);
            default -> throw new IllegalStateException("알림을 만들지 않는 이벤트입니다: " + event.eventType());
        };
    }

    private static NewNotification paid(CommerceEvent event) {
        long paidAmount = number(event.payload().path("amounts"), "paid", 0);
        return orderNotification(event, "결제가 완료되었습니다", money(paidAmount));
    }

    private static NewNotification declined(CommerceEvent event) {
        JsonNode retryable = event.payload().path("retryable");
        if (!retryable.isBoolean()) {
            throw invalid("다시 결제할 수 있는지 알 수 없습니다");
        }
        return orderNotification(
                event,
                retryable.booleanValue() ? "결제에 실패했습니다" : "결제에 실패해 주문이 취소되었습니다",
                optionalText(event.payload(), "reason")
                        .map(reason -> limited(reason, REASON_LENGTH))
                        .orElse("결제가 승인되지 않았습니다."));
    }

    private static NewNotification orderNotification(
            CommerceEvent event, String title, String detail) {
        return new NewNotification(
                event.eventId(),
                event.eventType(),
                title,
                productSummary(items(event.payload())) + " · " + detail,
                NotificationLinkType.ORDER,
                text(event.payload(), "orderNumber"),
                event.occurredAt());
    }

    private static NewNotification refunded(CommerceEvent event) {
        JsonNode refund = event.payload().path("refund");
        return new NewNotification(
                event.eventId(),
                event.eventType(),
                "환불이 완료되었습니다",
                productSummary(refundedItems(event.payload()))
                        + " · "
                        + money(number(refund, "amount", 0)),
                NotificationLinkType.REFUND,
                text(event.payload(), "orderNumber") + "/" + number(refund, "refundId", 1),
                event.occurredAt());
    }

    private static List<JsonNode> refundedItems(JsonNode order) {
        Set<Long> refundedItemIds = new HashSet<>();
        for (JsonNode refundItem : items(order.path("refund"))) {
            refundedItemIds.add(number(refundItem, "orderItemId", 1));
        }
        return items(order).stream()
                .filter(item -> refundedItemIds.contains(number(item, "orderItemId", 1)))
                .toList();
    }

    private static List<JsonNode> items(JsonNode parent) {
        List<JsonNode> items = new ArrayList<>();
        parent.path("items").forEach(items::add);
        if (items.isEmpty()) {
            throw invalid("품목이 없습니다");
        }
        return items;
    }

    /** "가을 니트 외 2건"처럼 줄인다. 이름을 저장하기 전의 주문이면 이름이 없다. */
    private static String productSummary(List<JsonNode> items) {
        if (items.isEmpty()) {
            throw invalid("환불한 품목이 주문에 없습니다");
        }
        return optionalText(items.getFirst(), "productName")
                .map(name -> limited(name, PRODUCT_NAME_LENGTH))
                .map(name -> items.size() > 1 ? name + " 외 " + (items.size() - 1) + "건" : name)
                .orElse("주문하신 상품");
    }
}
