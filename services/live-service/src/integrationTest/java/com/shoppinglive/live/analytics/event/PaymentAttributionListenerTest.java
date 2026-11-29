package com.shoppinglive.live.analytics.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.common.kafka.ContractViolationException;
import com.shoppinglive.common.security.test.JwtTestTokens;
import com.shoppinglive.live.broadcast.dto.BroadcastInput;
import com.shoppinglive.live.broadcast.service.BroadcastService;
import com.shoppinglive.live.security.LiveSecuritySupport;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** Kafka 없이 listener 메서드에 실제 직렬화 형식의 메시지를 넣어 H2 귀속 결과를 검증한다. */
@SpringBootTest
@DisplayName("결제 성공 방송 귀속 소비자")
class PaymentAttributionListenerTest extends LiveSecuritySupport {
    private static final String COUPON = "77777777-7777-4777-8777-777777777777";

    @Autowired PaymentAttributionListener listener;
    @Autowired BroadcastService broadcasts;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    private final Instant paidAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    private long broadcast() {
        String name = UUID.randomUUID().toString();
        return broadcasts
                .register(
                        JwtTestTokens.SELLER,
                        name,
                        new BroadcastInput(
                                name,
                                Instant.now(),
                                "arn:aws:ivs:channel/" + name,
                                "https://example.live-video.net/" + name))
                .getId();
    }

    private void click(long broadcastId, String member, long productId, Instant at) {
        jdbc.update(
                """
                INSERT INTO broadcast_interaction (broadcast_id, viewer_id, member_id, type, product_id, occurred_at)
                VALUES (?, ?, ?, 'PRODUCT_DETAIL_CLICK', ?, ?)
                """,
                broadcastId,
                UUID.randomUUID(),
                member,
                productId,
                Timestamp.from(at));
    }

    private long claimedPromotion(long broadcastId, String member, String couponId, Instant at) {
        jdbc.update(
                """
                INSERT INTO broadcast_promotion (broadcast_id, request_key, fingerprint, type, title, attributes,
                    status, version, created_at, updated_at)
                VALUES (?, ?, 'fp', 'COUPON_DROP', '쿠폰', ?, 'OPEN', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """,
                broadcastId,
                UUID.randomUUID().toString(),
                "{\"couponPolicyId\":\"" + couponId + "\"}");
        long promotionId =
                jdbc.queryForObject(
                        "SELECT MAX(id) FROM broadcast_promotion WHERE broadcast_id = ?",
                        Long.class,
                        broadcastId);
        jdbc.update(
                """
                INSERT INTO broadcast_interaction (broadcast_id, member_id, type, promotion_id, occurred_at)
                VALUES (?, ?, 'PROMOTION_CLAIM', ?, ?)
                """,
                broadcastId,
                member,
                promotionId,
                Timestamp.from(at));
        return promotionId;
    }

    private static Map<String, Object> order(String number, Long productId, long amount) {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("orderNumber", number);
        order.put("productName", "상품");
        order.put("amount", amount);
        if (productId != null) order.put("productId", productId);
        return order;
    }

    private ConsumerRecord<String, String> event(
            String type, String member, String couponId, List<Map<String, Object>> orders)
            throws JsonProcessingException {
        String group = "PG-" + UUID.randomUUID();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("paymentGroupId", 1);
        payload.put("groupNumber", group);
        payload.put("memberId", member);
        payload.put("currency", "KRW");
        payload.put("orderCount", orders.size());
        payload.put("orders", orders);
        payload.put("expiresAt", paidAt.plusSeconds(600).toString());
        if (couponId != null) payload.put("couponId", couponId);
        payload.put("paymentId", 1);
        payload.put("paidAmount", 1000);
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", UUID.randomUUID().toString());
        envelope.put("eventType", type);
        envelope.put("schemaVersion", 1);
        envelope.put("source", "commercecore-service");
        envelope.put("aggregateId", group);
        envelope.put("occurredAt", paidAt.toString());
        envelope.put("payload", payload);
        return new ConsumerRecord<>(
                PaymentAttributionListener.TOPIC, 0, 0, group, mapper.writeValueAsString(envelope));
    }

    private List<Map<String, Object>> attributed(String member) {
        return jdbc.queryForList(
                "SELECT order_number, broadcast_id, product_id, amount, quantity, payment_group_number,"
                        + " clicked_at, paid_at"
                        + " FROM broadcast_attributed_order WHERE member_id = ? ORDER BY order_number",
                member);
    }

    private static Instant instant(Object value) {
        return value instanceof java.time.OffsetDateTime time
                ? time.toInstant()
                : ((Timestamp) value).toInstant();
    }

    @Test
    @DisplayName("결제 직전 24시간 안의 같은 회원·상품 마지막 클릭 방송에 주문을 귀속하고 창 밖 클릭과 다른 회원은 무시한다")
    void attributesToLastClickWithinWindow() throws Exception {
        String member = UUID.randomUUID().toString();
        long older = broadcast(), latest = broadcast(), stale = broadcast();
        click(older, member, 501L, paidAt.minus(Duration.ofHours(3)));
        click(latest, member, 501L, paidAt.minus(Duration.ofMinutes(10)));
        click(stale, member, 502L, paidAt.minus(Duration.ofHours(25)));
        click(stale, UUID.randomUUID().toString(), 503L, paidAt.minusSeconds(60));

        listener.consume(
                event(
                        "PaymentSucceeded",
                        member,
                        null,
                        List.of(
                                order("O-1", 501L, 12000),
                                order("O-2", 502L, 3000),
                                order("O-3", 503L, 4000))));

        var rows = attributed(member);
        assertThat(rows).hasSize(1);
        var row = rows.get(0);
        assertThat(row.get("order_number")).isEqualTo("O-1");
        assertThat(row.get("broadcast_id")).isEqualTo(latest);
        assertThat(row.get("product_id")).isEqualTo(501L);
        assertThat(row.get("amount")).isEqualTo(12000L);
        // 수량이 없는 이전 형식은 1개다.
        assertThat(row.get("quantity")).isEqualTo(1);
        assertThat(instant(row.get("clicked_at"))).isEqualTo(paidAt.minus(Duration.ofMinutes(10)));
        assertThat(instant(row.get("paid_at"))).isEqualTo(paidAt);
    }

    @Test
    @DisplayName("같은 결제 이벤트를 다시 받아도 주문 귀속과 쿠폰 사용은 한 번만 남는다")
    void redeliveryIsIdempotent() throws Exception {
        String member = UUID.randomUUID().toString();
        long id = broadcast();
        click(id, member, 601L, paidAt.minusSeconds(30));
        long promotionId = claimedPromotion(id, member, COUPON, paidAt.minusSeconds(60));
        var record = event("PaymentSucceeded", member, COUPON, List.of(order("O-R", 601L, 5000)));

        listener.consume(record);
        listener.consume(record);

        assertThat(attributed(member)).hasSize(1);
        assertThat(
                        jdbc.queryForList(
                                "SELECT promotion_id, payment_group_number FROM broadcast_promotion_coupon_use WHERE member_id = ?",
                                member))
                .singleElement()
                .satisfies(
                        use -> {
                            assertThat(use.get("promotion_id")).isEqualTo(promotionId);
                            assertThat(use.get("payment_group_number")).isEqualTo(record.key());
                        });
    }

    @Test
    @DisplayName("결제 쿠폰은 같은 쿠폰을 가리키는 가장 최근 방송 프로모션 발급에 연결하고 다른 쿠폰 발급은 무시한다")
    void recordsCouponUseForMatchingPromotion() throws Exception {
        String member = UUID.randomUUID().toString();
        long first = broadcast(), second = broadcast();
        claimedPromotion(first, member, COUPON, paidAt.minus(Duration.ofDays(2)));
        long recent = claimedPromotion(second, member, COUPON, paidAt.minus(Duration.ofHours(1)));
        claimedPromotion(
                second,
                member,
                "88888888-8888-4888-8888-888888888888",
                paidAt.minus(Duration.ofMinutes(1)));

        listener.consume(event("PaymentSucceeded", member, COUPON, List.of(order("O-C", 1L, 1))));

        assertThat(
                        jdbc.queryForList(
                                "SELECT promotion_id FROM broadcast_promotion_coupon_use WHERE member_id = ?",
                                Long.class,
                                member))
                .containsExactly(recent);
    }

    @Test
    @DisplayName("상품·쿠폰 ID가 없는 이전 형식과 결제 성공 외 이벤트는 귀속 없이 정상 처리한다")
    void toleratesLegacyFormatAndIgnoresOtherEvents() throws Exception {
        String member = UUID.randomUUID().toString();
        long id = broadcast();
        click(id, member, 701L, paidAt.minusSeconds(30));
        claimedPromotion(id, member, COUPON, paidAt.minusSeconds(30));

        listener.consume(event("PaymentSucceeded", member, null, List.of(order("O-L", null, 1))));
        listener.consume(event("PaymentFailed", member, COUPON, List.of(order("O-F", 701L, 1))));

        assertThat(attributed(member)).isEmpty();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM broadcast_promotion_coupon_use WHERE member_id = ?",
                                Integer.class,
                                member))
                .isZero();
    }

    private long onAir(long productId, Instant startedAt, Instant endedAt) {
        long id = broadcast();
        jdbc.update(
                "UPDATE broadcast SET started_at = ?, ended_at = ? WHERE id = ?",
                startedAt == null ? null : Timestamp.from(startedAt),
                endedAt == null ? null : Timestamp.from(endedAt),
                id);
        jdbc.update(
                """
                INSERT INTO broadcast_product (broadcast_id, product_id, sales_id, position, created_at, updated_at)
                VALUES (?, ?, ?, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """,
                id,
                productId,
                productId);
        return id;
    }

    @Test
    @DisplayName("결제 시각에 방송 중이던 연결 상품 주문은 클릭 없이도 모든 해당 방송에 수량·결제 묶음과 함께 한 번 남는다")
    void recordsWindowOrdersForEveryBroadcastOnAir() throws Exception {
        String member = UUID.randomUUID().toString();
        long product = 8801;
        long running = onAir(product, paidAt.minusSeconds(600), null);
        long endsNow = onAir(product, paidAt.minusSeconds(600), paidAt);
        long startsNow = onAir(product, paidAt, null);
        onAir(product, paidAt.minusSeconds(600), paidAt.minusSeconds(1));
        onAir(product, paidAt.plusSeconds(1), null);
        onAir(product, null, null);
        onAir(product + 1, paidAt.minusSeconds(600), null);
        Map<String, Object> order = order("O-W", product, 30000);
        order.put("quantity", 3);
        var record = event("PaymentSucceeded", member, null, List.of(order));

        listener.consume(record);
        listener.consume(record);

        assertThat(attributed(member)).isEmpty();
        var rows =
                jdbc.queryForList(
                        "SELECT broadcast_id, payment_group_number, product_id, amount, quantity, paid_at"
                                + " FROM broadcast_window_order WHERE member_id = ? ORDER BY broadcast_id",
                        member);
        assertThat(rows)
                .extracting(row -> row.get("broadcast_id"))
                .containsExactly(running, endsNow, startsNow);
        assertThat(rows)
                .allSatisfy(
                        row -> {
                            assertThat(row.get("payment_group_number")).isEqualTo(record.key());
                            assertThat(row.get("product_id")).isEqualTo(product);
                            assertThat(row.get("amount")).isEqualTo(30000L);
                            assertThat(row.get("quantity")).isEqualTo(3);
                            assertThat(instant(row.get("paid_at"))).isEqualTo(paidAt);
                        });
    }

    @Test
    @DisplayName("귀속 주문에도 이벤트의 수량과 결제 묶음 번호를 남긴다")
    void attributionKeepsQuantityAndGroup() throws Exception {
        String member = UUID.randomUUID().toString();
        long id = broadcast();
        click(id, member, 8901L, paidAt.minusSeconds(30));
        Map<String, Object> order = order("O-Q", 8901L, 20000);
        order.put("quantity", 2);
        var record = event("PaymentSucceeded", member, null, List.of(order));

        listener.consume(record);

        assertThat(attributed(member))
                .singleElement()
                .satisfies(
                        row -> {
                            assertThat(row.get("quantity")).isEqualTo(2);
                            assertThat(row.get("payment_group_number")).isEqualTo(record.key());
                        });
    }

    @Test
    @DisplayName("해석할 수 없는 JSON과 귀속 필수 필드가 빠진 결제 성공은 재시도 없이 DLT로 보낼 예외를 던진다")
    void rejectsUnreadableMessages() throws Exception {
        assertThatThrownBy(
                        () ->
                                listener.consume(
                                        new ConsumerRecord<>(
                                                PaymentAttributionListener.TOPIC,
                                                0,
                                                0,
                                                "key",
                                                "{not json")))
                .isInstanceOf(JsonProcessingException.class);
        var orders = new ArrayList<Map<String, Object>>(List.of(order("O-X", 1L, 1)));
        var missingMember = event("PaymentSucceeded", null, null, orders);
        assertThatThrownBy(() -> listener.consume(missingMember))
                .isInstanceOf(ContractViolationException.class);
        orders.set(0, Map.of("orderNumber", "O-Y", "amount", 1, "productId", "abc"));
        var invalidProduct = event("PaymentSucceeded", UUID.randomUUID().toString(), null, orders);
        assertThatThrownBy(() -> listener.consume(invalidProduct))
                .isInstanceOf(ContractViolationException.class);
        for (Object quantity : new Object[] {0, -1, 1.5, "2"}) {
            orders.set(0, Map.of("orderNumber", "O-Z", "amount", 1, "quantity", quantity));
            var invalidQuantity =
                    event("PaymentSucceeded", UUID.randomUUID().toString(), null, orders);
            assertThatThrownBy(() -> listener.consume(invalidQuantity))
                    .isInstanceOf(ContractViolationException.class);
        }
    }
}
