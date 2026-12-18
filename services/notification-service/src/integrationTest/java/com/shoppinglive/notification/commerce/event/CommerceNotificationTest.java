package com.shoppinglive.notification.commerce.event;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.notification.event.InvalidEventMessageException;
import com.shoppinglive.notification.inbox.repository.NotificationWriteRepository;
import com.shoppinglive.notification.sales.repository.RestockAlertRepository;
import com.shoppinglive.notification.sales.service.RestockAlertService;
import java.util.*;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@DisplayName("거래 결과 알림")
class CommerceNotificationTest {
    private io.micrometer.core.instrument.simple.SimpleMeterRegistry metrics;
    private JdbcTemplate jdbc;
    private OrderEventListener orderListener;
    private CouponEventListener couponListener;
    private RestockEventListener restockListener;
    private static final String MEMBER = "11111111-1111-4111-8111-111111111111";
    private static final String ORDER_KEY = "order:9001";
    private static final String ORDER_NUMBER = "PG-22222222-2222-4222-8222-222222222222";
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setup() {
        var ds =
                new DriverManagerDataSource(
                        "jdbc:h2:mem:commerce_notification_"
                                + UUID.randomUUID()
                                + ";MODE=PostgreSQL",
                        "sa",
                        "");
        // 연결이 닫혀도 같은 테스트의 사본을 유지한다.
        ds.setUrl(ds.getUrl() + ";DB_CLOSE_DELAY=-1");
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(ds);
        metrics = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        var observation =
                new com.shoppinglive.notification.observability.ConsumerObservation(
                        new com.shoppinglive.common.observability.BusinessTelemetry(metrics));
        var repository =
                new org.springframework.aop.aspectj.annotation.AspectJProxyFactory(
                        new NotificationWriteRepository(new NamedParameterJdbcTemplate(ds)));
        repository.addAspect(observation);
        var writeRepository = repository.<NotificationWriteRepository>getProxy();
        orderListener = observed(new OrderEventListener(writeRepository), observation);
        couponListener = observed(new CouponEventListener(writeRepository), observation);
        restockListener =
                new RestockEventListener(
                        new RestockAlertService(
                                new RestockAlertRepository(new NamedParameterJdbcTemplate(ds)),
                                writeRepository));
    }

    private static <T> T observed(T listener, Object observation) {
        var delivery = new org.springframework.aop.aspectj.annotation.AspectJProxyFactory(listener);
        delivery.addAspect(observation);
        return delivery.getProxy();
    }

    @Test
    @DisplayName("[NOTI-ORDER-01][NOTI-ORDER-02] 결제 완료를 한 건 저장하고 같은 이벤트의 재전달은 무시한다")
    void paymentDeduplicatesAndIncludesProduct() throws Exception {
        var event = event("OrderPaid", Map.of("paidAt", "2026-10-17T00:00:00Z"));
        orderListener.consume(record(event, ORDER_KEY));
        orderListener.consume(record(event, ORDER_KEY));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification", Integer.class))
                .isEqualTo(1);
        assertThat(metrics.get("shoppinglive.consumer").tag("result", "applied").timer().count())
                .isEqualTo(1);
        assertThat(
                        metrics.get("shoppinglive.consumer")
                                .tag("result", "duplicate_or_no_recipient")
                                .timer()
                                .count())
                .isEqualTo(1);
        var row = jdbc.queryForMap("SELECT * FROM notification");
        assertThat(row.get("member_id")).isEqualTo(MEMBER);
        assertThat(row.get("body")).isEqualTo("가을 니트 외 1건 · 10,000원");
        assertThat(row.get("link_type")).isEqualTo("ORDER");
        assertThat(row.get("link_value")).isEqualTo(ORDER_NUMBER);
    }

    @Test
    @DisplayName("[NOTI-ORDER-03][NOTI-ORDER-05][NOTI-ORDER-06] 거절·만료·부분 환불을 구분하고 환불 상세 식별자를 보존한다")
    void terminalResultsAndRefundLink() throws Exception {
        orderListener.consume(record(declined("잔액이 부족합니다.", true), ORDER_KEY));
        orderListener.consume(record(declined(null, false), ORDER_KEY));
        orderListener.consume(record(event("OrderExpired", Map.of()), ORDER_KEY));
        orderListener.consume(
                record(
                        event(
                                "OrderRefunded",
                                Map.of(
                                        "refund",
                                        Map.of(
                                                "refundId",
                                                42,
                                                "amount",
                                                5000,
                                                "items",
                                                List.of(Map.of("orderItemId", 2))))),
                        ORDER_KEY));
        assertThat(
                        jdbc.queryForList(
                                "SELECT title || '|' || body FROM notification ORDER BY id",
                                String.class))
                .containsExactly(
                        "결제에 실패했습니다|가을 니트 외 1건 · 잔액이 부족합니다.",
                        "결제에 실패해 주문이 취소되었습니다|가을 니트 외 1건 · 결제가 승인되지 않았습니다.",
                        "주문이 자동 취소되었습니다|가을 니트 외 1건 · 제한 시간 안에 결제가 확인되지 않았습니다.",
                        "환불이 완료되었습니다|머플러 · 5,000원");
        var refund =
                jdbc.queryForMap("SELECT * FROM notification WHERE event_type='OrderRefunded'");
        assertThat(refund.get("link_type")).isEqualTo("REFUND");
        assertThat(refund.get("link_value")).isEqualTo(ORDER_NUMBER + "/42");
    }

    @Test
    @DisplayName(
            "[NOTI-COUPON-01][NOTI-COUPON-02] 서비스를 나누기 전의 쿠폰 이벤트와 opaque 쿠폰 ID를 허용하며 사용 만료 시각을 안내한다")
    void couponKeepsOpaqueId() throws Exception {
        Map<String, Object> envelope = event("CouponIssued", Map.of());
        envelope.put("source", "commerce-service");
        envelope.put("aggregateId", "coupon-opaque-id");
        envelope.put(
                "payload",
                Map.of(
                        "couponId",
                        "coupon-opaque-id",
                        "memberId",
                        MEMBER,
                        "name",
                        "가을 쿠폰",
                        "fixedDiscount",
                        1000,
                        "expiresAt",
                        "2026-12-01T00:00:00Z"));
        couponListener.consume(record(envelope, "coupon-opaque-id"));
        var row = jdbc.queryForMap("SELECT * FROM notification");
        assertThat(row.get("link_type")).isEqualTo("COUPON");
        assertThat(row.get("body")).isEqualTo("가을 쿠폰 · 1,000원 할인 · 2026.12.01 09:00까지 사용 가능");
    }

    @Test
    @DisplayName("[NOTI-ORDER-04][NOTI-COUPON-03] 결제 시작, 쿠폰 표시, 모르는 이벤트는 알림을 만들지 않는다")
    void ignoresUnusedEvents() throws Exception {
        for (String type : List.of("OrderPaymentStarted", "FutureEvent")) {
            orderListener.consume(record(event(type, Map.of()), ORDER_KEY));
        }
        couponListener.consume(record(Map.of("eventType", "CouponUpdated"), "coupon"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification", Integer.class))
                .isZero();
    }

    @Test
    @DisplayName("[NOTI-ORDER-07] 잘못된 key·금액·봉투는 저장 전에 거부한다")
    void rejectsInvalidBeforeWrite() throws Exception {
        var valid = event("OrderPaid", Map.of());
        assertInvalid(valid, "order:1");
        assertInvalid(event("OrderPaid", Map.of("amounts", Map.of("paid", -1))), ORDER_KEY);
        valid.put("source", "other-service");
        assertInvalid(valid, ORDER_KEY);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification", Integer.class))
                .isZero();
    }

    @Test
    @DisplayName("[NOTI-RESTOCK-04] 재입고 시각 전에 신청한 회원에게만 한 번 알리고 그 신청을 지우며 늦은 신청은 남긴다")
    void restockNotifiesEarlierSubscribersOnce() throws Exception {
        String lateMember = "33333333-3333-4333-8333-333333333333";
        subscribe(MEMBER, 501, "2026-10-16T00:00:00Z");
        subscribe(lateMember, 501, "2026-10-18T00:00:00Z");
        var restock =
                new LinkedHashMap<String, Object>(
                        Map.of(
                                "eventId",
                                UUID.randomUUID().toString(),
                                "eventType",
                                "SkuRestocked",
                                "schemaVersion",
                                1,
                                "source",
                                "commercecore-service",
                                "aggregateId",
                                "sku:501",
                                "occurredAt",
                                "2026-10-17T00:00:00Z",
                                "payload",
                                Map.of(
                                        "skuId",
                                        501,
                                        "productId",
                                        72,
                                        "productName",
                                        "가을 니트",
                                        "optionName",
                                        "M",
                                        "available",
                                        3,
                                        "restockedAt",
                                        "2026-10-17T00:00:00Z")));

        restockListener.consume(record(restock, "sku:501"));
        restockListener.consume(record(restock, "sku:501"));

        assertThat(
                        jdbc.queryForList(
                                "SELECT member_id || '|' || body FROM notification", String.class))
                .containsExactly(MEMBER + "|가을 니트 · M");
        assertThat(jdbc.queryForList("SELECT member_id FROM restock_alert", String.class))
                .containsExactly(lateMember);
    }

    private void subscribe(String member, long skuId, String createdAt) {
        jdbc.update(
                "INSERT INTO restock_alert (member_id, sku_id, product_id, created_at, updated_at)"
                        + " VALUES (?, ?, 72, CAST(? AS TIMESTAMP WITH TIME ZONE), CAST(? AS TIMESTAMP WITH TIME ZONE))",
                member,
                skuId,
                createdAt,
                createdAt);
    }

    private void assertInvalid(Map<String, Object> event, String key) {
        assertThatThrownBy(() -> orderListener.consume(record(event, key)))
                .isInstanceOf(InvalidEventMessageException.class);
    }

    private Map<String, Object> declined(String reason, boolean retryable) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", reason);
        details.put("retryable", retryable);
        return event("OrderPaymentDeclined", details);
    }

    private Map<String, Object> event(String type, Map<String, Object> details) {
        var payload = new LinkedHashMap<String, Object>();
        payload.putAll(
                Map.of(
                        "orderNumber",
                        ORDER_NUMBER,
                        "memberId",
                        MEMBER,
                        "amounts",
                        Map.of("paid", 10000),
                        "items",
                        List.of(
                                Map.of("orderItemId", 1, "productName", "가을 니트"),
                                Map.of("orderItemId", 2, "productName", "머플러"))));
        payload.putAll(details);
        return new LinkedHashMap<>(
                Map.of(
                        "eventId",
                        UUID.randomUUID().toString(),
                        "eventType",
                        type,
                        "schemaVersion",
                        1,
                        "source",
                        "commercecore-service",
                        "aggregateId",
                        ORDER_KEY,
                        "occurredAt",
                        "2026-10-17T00:00:00Z",
                        "payload",
                        payload));
    }

    private ConsumerRecord<String, String> record(Map<String, Object> event, String key)
            throws Exception {
        return new ConsumerRecord<>("topic", 0, 1, key, mapper.writeValueAsString(event));
    }
}
