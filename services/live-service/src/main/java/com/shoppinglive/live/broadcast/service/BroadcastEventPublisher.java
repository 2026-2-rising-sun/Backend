package com.shoppinglive.live.broadcast.service;

import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.outbox.EventOutbox;
import com.shoppinglive.live.broadcast.entity.Broadcast;
import com.shoppinglive.live.broadcast.event.LiveBroadcastEndedPayload;
import com.shoppinglive.live.broadcast.event.LiveBroadcastEventContract;
import com.shoppinglive.live.broadcast.event.LiveBroadcastEventType;
import com.shoppinglive.live.broadcast.event.LiveBroadcastScheduledPayload;
import com.shoppinglive.live.broadcast.event.LiveBroadcastStartedPayload;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 방송 상태 전이를 live.broadcast.v1 이벤트로 outbox 에 기록한다. 실제 전이가 일어난 트랜잭션 안에서, flush 로 version 이 오른 뒤에 불러야
 * 한다. 새 방송 이벤트는 여기에 메서드 하나와 payload 하나를 더하면 된다.
 */
@Component
public class BroadcastEventPublisher {
    private final EventOutbox outbox;

    public BroadcastEventPublisher(final EventOutbox outbox) {
        this.outbox = outbox;
    }

    /** 등록·일정 변경 때 부른다. 알림 서비스가 시작 임박 알림 시각을 계산하는 근거다. */
    public void scheduled(final Broadcast broadcast) {
        publish(
                LiveBroadcastEventType.LiveBroadcastScheduled,
                broadcast,
                Instant.now(),
                new LiveBroadcastScheduledPayload(
                        broadcast.getId(),
                        broadcast.getVersion(),
                        broadcast.getTitle(),
                        broadcast.getScheduledAt()));
    }

    public void started(final Broadcast broadcast, final List<Long> productIds) {
        publish(
                LiveBroadcastEventType.LiveBroadcastStarted,
                broadcast,
                broadcast.getStartedAt(),
                new LiveBroadcastStartedPayload(
                        broadcast.getId(),
                        broadcast.getVersion(),
                        broadcast.getTitle(),
                        broadcast.getScheduledAt(),
                        broadcast.getStartedAt(),
                        productIds));
    }

    public void ended(final Broadcast broadcast, final List<Long> closedPromotionIds) {
        publish(
                LiveBroadcastEventType.LiveBroadcastEnded,
                broadcast,
                broadcast.getEndedAt(),
                new LiveBroadcastEndedPayload(
                        broadcast.getId(),
                        broadcast.getVersion(),
                        broadcast.getStartedAt(),
                        broadcast.getEndedAt(),
                        closedPromotionIds));
    }

    private void publish(
            final LiveBroadcastEventType type,
            final Broadcast broadcast,
            final Instant occurredAt,
            final Object payload) {
        outbox.storeEvent(
                LiveBroadcastEventContract.TOPIC_NAME,
                EventEnvelope.create(
                        type.name(),
                        LiveBroadcastEventContract.SCHEMA_VERSION,
                        LiveBroadcastEventContract.SOURCE,
                        LiveBroadcastEventContract.messageKey(broadcast.getId()),
                        occurredAt,
                        payload));
    }
}
