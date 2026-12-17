package com.shoppinglive.notification.commerce.event;

import static com.shoppinglive.notification.commerce.event.CommerceEvent.instant;
import static com.shoppinglive.notification.commerce.event.CommerceEvent.limited;
import static com.shoppinglive.notification.commerce.event.CommerceEvent.money;
import static com.shoppinglive.notification.commerce.event.CommerceEvent.number;
import static com.shoppinglive.notification.commerce.event.CommerceEvent.text;

import com.fasterxml.jackson.databind.JsonNode;
import com.shoppinglive.notification.inbox.entity.NotificationLinkType;
import com.shoppinglive.notification.inbox.repository.NewNotification;
import com.shoppinglive.notification.inbox.repository.NotificationWriteRepository;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** 쿠폰을 받은 회원에게 알린다. 등록과 소진 이벤트는 쓰지 않는다. */
@Component
public class CouponEventListener {
    private static final Set<String> USED_EVENT_TYPES = Set.of("CouponIssued");
    private static final DateTimeFormatter EXPIRY =
            DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm").withZone(ZoneId.of("Asia/Seoul"));

    private final NotificationWriteRepository notifications;

    public CouponEventListener(NotificationWriteRepository notifications) {
        this.notifications = notifications;
    }

    @KafkaListener(topics = "commerce.coupon-info.v1")
    public void consume(ConsumerRecord<String, String> record) {
        CommerceEvent.parse(record, USED_EVENT_TYPES)
                .ifPresent(
                        event ->
                                notifications.createAll(
                                        toNotification(event), List.of(event.memberId())));
    }

    private static NewNotification toNotification(CommerceEvent event) {
        JsonNode coupon = event.payload();
        return new NewNotification(
                event.eventId(),
                event.eventType(),
                "쿠폰이 발급되었습니다",
                "%s · %s 할인 · %s까지 사용 가능"
                        .formatted(
                                limited(text(coupon, "name"), 120),
                                money(number(coupon, "fixedDiscount", 1)),
                                EXPIRY.format(instant(coupon, "expiresAt"))),
                NotificationLinkType.COUPON,
                text(coupon, "couponId"),
                event.occurredAt());
    }
}
