package com.shoppinglive.live.analytics.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.common.security.test.JwtTestTokens;
import com.shoppinglive.live.analytics.dto.InteractionInput;
import com.shoppinglive.live.analytics.entity.InteractionType;
import com.shoppinglive.live.analytics.event.PaymentAttributionListener;
import com.shoppinglive.live.broadcast.dto.BroadcastInput;
import com.shoppinglive.live.broadcast.service.BroadcastService;
import com.shoppinglive.live.security.LiveSecuritySupport;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** Flyway 스키마(CHECK·FK·ON CONFLICT·uuid·timestamptz)에서 시청 분·상호작용·결제 귀속 저장을 끝까지 검증한다. */
@SpringBootTest
@ActiveProfiles({"test", "postgres"})
@Tag("postgres")
@EnabledIfEnvironmentVariable(named = "LIVE_PG_TEST", matches = "1")
@DisplayName("실제 PostgreSQL 방송 분석 기록")
class PostgresEngagementTest extends LiveSecuritySupport {
    private static final String COUPON = "99999999-9999-4999-8999-999999999999";

    @Autowired EngagementRecorder engagement;
    @Autowired PaymentAttributionListener listener;
    @Autowired BroadcastService broadcasts;
    @Autowired JdbcTemplate jdbc;

    private long liveBroadcast() {
        String name = UUID.randomUUID().toString();
        long id =
                broadcasts
                        .register(
                                JwtTestTokens.SELLER,
                                name,
                                new BroadcastInput(
                                        name,
                                        Instant.now(),
                                        "arn:aws:ivs:channel/" + name,
                                        "https://example.live-video.net/" + name))
                        .getId();
        jdbc.update(
                "UPDATE broadcast SET status = 'LIVE', started_at = now() - interval '2 minutes' WHERE id = ?",
                id);
        return id;
    }

    @Test
    @DisplayName("heartbeat 분 기록·상품 클릭·쿠폰 발급이 저장되고 결제 성공이 같은 방송과 프로모션에 한 번만 귀속된다")
    void recordsEngagementAndAttributesPayment() throws Exception {
        long id = liveBroadcast();
        String member = UUID.randomUUID().toString();
        UUID viewer = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO broadcast_product (created_at, updated_at, broadcast_id, product_id, sales_id, position)
                VALUES (now(), now(), ?, 801, 801, 0)
                """,
                id);
        jdbc.update(
                """
                INSERT INTO broadcast_promotion (broadcast_id, request_key, fingerprint, type, title, attributes,
                    status, version, created_at, updated_at)
                VALUES (?, ?, 'fp', 'COUPON_DROP', '쿠폰', ?, 'OPEN', 0, now(), now())
                """,
                id,
                UUID.randomUUID().toString(),
                "{\"couponPolicyId\":\"" + COUPON + "\"}");
        long promotionId =
                jdbc.queryForObject(
                        "SELECT id FROM broadcast_promotion WHERE broadcast_id = ?",
                        Long.class,
                        id);

        engagement.recordWatchMinute(id, viewer, member);
        engagement.recordWatchMinute(id, viewer, member);
        engagement.recordWatchMinute(id, UUID.randomUUID(), null);
        engagement.recordInteraction(
                id,
                member,
                new InteractionInput(viewer, InteractionType.PRODUCT_DETAIL_CLICK, 801L, null));
        engagement.recordInteraction(
                id,
                null,
                new InteractionInput(viewer, InteractionType.PROMOTION_CLOSE, null, promotionId));
        engagement.recordPromotionClaim(id, promotionId, member);
        engagement.recordInteraction(
                id,
                null,
                new InteractionInput(viewer, InteractionType.BROADCAST_ENTER, null, null));
        engagement.recordInteraction(
                id,
                member,
                new InteractionInput(viewer, InteractionType.ALERT_SUBSCRIBE, null, null));

        assertThat(
                        jdbc.queryForList(
                                "SELECT minute_offset FROM viewer_watch_minute WHERE broadcast_id = ?",
                                Integer.class,
                                id))
                .hasSize(2)
                .allSatisfy(minute -> assertThat(minute).isBetween(2, 3));
        assertThat(
                        jdbc.queryForList(
                                "SELECT type FROM broadcast_interaction WHERE broadcast_id = ? ORDER BY id",
                                String.class,
                                id))
                .containsExactly(
                        "PRODUCT_DETAIL_CLICK",
                        "PROMOTION_CLOSE",
                        "PROMOTION_CLAIM",
                        "BROADCAST_ENTER",
                        "ALERT_SUBSCRIBE");

        String group = "PG-" + UUID.randomUUID();
        String event =
                """
                {"eventId":"%s","eventType":"PaymentSucceeded","schemaVersion":1,"source":"commercecore-service",
                 "aggregateId":"%s","occurredAt":"%s","payload":{"paymentGroupId":1,"groupNumber":"%s",
                 "memberId":"%s","currency":"KRW","orderCount":1,"orders":[{"orderNumber":"%s","productName":"상품",
                 "amount":15000,"productId":801,"quantity":2}],"expiresAt":"%s","couponId":"%s","paymentId":1,"paidAmount":15000}}
                """
                        .formatted(
                                UUID.randomUUID(),
                                group,
                                Instant.now(),
                                group,
                                member,
                                "O-" + group,
                                Instant.now().plusSeconds(600),
                                COUPON);
        var record = new ConsumerRecord<>("commerce.payment-group.v1", 0, 0, group, event);
        listener.consume(record);
        listener.consume(record);

        assertThat(
                        jdbc.queryForMap(
                                "SELECT broadcast_id, amount, quantity, payment_group_number"
                                        + " FROM broadcast_attributed_order WHERE member_id = ?",
                                member))
                .containsEntry("broadcast_id", id)
                .containsEntry("amount", 15000L)
                .containsEntry("quantity", 2)
                .containsEntry("payment_group_number", group);
        assertThat(
                        jdbc.queryForMap(
                                "SELECT broadcast_id, amount, quantity FROM broadcast_window_order"
                                        + " WHERE order_number = ? AND broadcast_id = ?",
                                "O-" + group,
                                id))
                .containsEntry("amount", 15000L)
                .containsEntry("quantity", 2);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT payment_group_number FROM broadcast_promotion_coupon_use"
                                        + " WHERE promotion_id = ? AND member_id = ?",
                                String.class,
                                promotionId,
                                member))
                .isEqualTo(group);
    }
}
