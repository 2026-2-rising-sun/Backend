package com.shoppinglive.notification.commerce.event;

import static com.shoppinglive.notification.commerce.event.CommerceEvent.limited;
import static com.shoppinglive.notification.commerce.event.CommerceEvent.number;
import static com.shoppinglive.notification.commerce.event.CommerceEvent.optionalText;
import static com.shoppinglive.notification.commerce.event.CommerceEvent.text;

import com.fasterxml.jackson.databind.JsonNode;
import com.shoppinglive.notification.inbox.entity.NotificationLinkType;
import com.shoppinglive.notification.inbox.repository.NewNotification;
import com.shoppinglive.notification.sales.service.RestockAlertService;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** 재입고를 신청한 회원에게 알린다. 같은 토픽의 가격·재고 변경은 쓰지 않는다. */
@Component
public class RestockEventListener {
    private static final Set<String> USED_EVENT_TYPES = Set.of("SkuRestocked");
    private static final int PRODUCT_NAME_LENGTH = 120;
    private static final int OPTION_NAME_LENGTH = 200;

    private final RestockAlertService alerts;

    public RestockEventListener(RestockAlertService alerts) {
        this.alerts = alerts;
    }

    @KafkaListener(topics = "commerce.catalog.sku-changes.v1")
    public void consume(ConsumerRecord<String, String> record) {
        CommerceEvent.parse(record, USED_EVENT_TYPES)
                .ifPresent(
                        event ->
                                alerts.notifySubscribers(
                                        number(event.payload(), "skuId", 1),
                                        toNotification(event)));
    }

    private static NewNotification toNotification(CommerceEvent event) {
        JsonNode restock = event.payload();
        String productName = limited(text(restock, "productName"), PRODUCT_NAME_LENGTH);
        return new NewNotification(
                event.eventId(),
                event.eventType(),
                "신청하신 상품이 재입고되었습니다",
                optionalText(restock, "optionName")
                        .map(option -> productName + " · " + limited(option, OPTION_NAME_LENGTH))
                        .orElse(productName),
                NotificationLinkType.PRODUCT,
                Long.toString(number(restock, "productId", 1)),
                event.occurredAt());
    }
}
