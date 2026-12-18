package com.shoppinglive.commercecore.refund.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.coupon.entity.MemberCoupon;
import com.shoppinglive.commercecore.coupon.repository.MemberCouponRepository;
import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.order.event.OrderEventOutbox;
import com.shoppinglive.commercecore.order.repository.OrderItemRepository;
import com.shoppinglive.commercecore.order.service.OrderRefundService;
import com.shoppinglive.commercecore.refund.dto.*;
import com.shoppinglive.commercecore.refund.entity.*;
import com.shoppinglive.commercecore.refund.event.RefundRequestOutbox;
import com.shoppinglive.commercecore.refund.exception.RefundConflictException;
import com.shoppinglive.commercecore.refund.repository.*;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.event.SkuSnapshotOutbox;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.common.outbox.EventOutbox;
import com.shoppinglive.common.outbox.OutboxMessage;
import com.shoppinglive.common.outbox.OutboxMessageRepository;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.*;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("postgres")
@SpringBootTest(
        classes = RefundPostgresTest.Config.class,
        properties = {
            "spring.flyway.locations=classpath:db/migration",
            "spring.jpa.hibernate.ddl-auto=validate"
        },
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RefundPostgresTest {
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
        DataSourceAutoConfiguration.class,
        JdbcTemplateAutoConfiguration.class,
        FlywayAutoConfiguration.class,
        HibernateJpaAutoConfiguration.class,
        TransactionAutoConfiguration.class,
        JacksonAutoConfiguration.class
    })
    @EntityScan(
            basePackageClasses = {
                RefundRequest.class,
                OrderItem.class,
                Sku.class,
                MemberCoupon.class,
                OutboxMessage.class
            })
    @EnableJpaRepositories(
            basePackageClasses = {
                RefundRequestRepository.class,
                OrderItemRepository.class,
                SkuRepository.class,
                MemberCouponRepository.class,
                OutboxMessageRepository.class
            })
    @Import({
        RefundService.class,
        RefundRequestOutbox.class,
        EventOutbox.class,
        OrderRefundService.class,
        OrderEventOutbox.class,
        SkuService.class,
        CouponRedemptionService.class
    })
    static class Config {}

    private static final String SCHEMA = "refund_" + UUID.randomUUID().toString().replace("-", "");
    private static final String URL = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
    private static final String USER = System.getenv("COMMERCECORE_TEST_POSTGRES_USER");
    private static final String PASSWORD = System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> URL);
        properties.add("spring.datasource.username", () -> USER);
        properties.add("spring.datasource.password", () -> PASSWORD);
        properties.add("spring.datasource.hikari.schema", () -> SCHEMA);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @AfterAll
    static void removeSchema() throws SQLException {
        try (var con = DriverManager.getConnection(URL, USER, PASSWORD);
                var stmt = con.createStatement()) {
            stmt.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    final UUID memberId = UUID.randomUUID();

    @Autowired RefundService refunds;
    @Autowired JdbcTemplate jdbc;
    @Autowired SkuRepository skuRepository;
    @Autowired SkuService skus;
    @Autowired TransactionTemplate transactions;
    @Autowired ObjectMapper objectMapper;
    @Autowired RefundRequestRepository refundRequests;
    @MockitoSpyBean RefundRequestOutbox outbox;
    @MockitoBean SkuSnapshotOutbox snapshots;

    @BeforeEach
    void setUp() {
        jdbc.execute(
                "TRUNCATE orders, order_item, refund_request, refund_item, sku, member_coupon, event_outbox");
        jdbc.update(
                """
                INSERT INTO orders(id, member_id, order_number, request_key, is_cart_order, status, total_amount,
                    discount_amount, expires_at, paid_at, created_at, updated_at)
                VALUES (1,?,'ord','key',false,'PAID',13000,4000,now(),now(),now(),now())
                """,
                memberId.toString());
        jdbc.update(
                """
                INSERT INTO order_item(id,order_id,quantity,unit_price,discount_amount,sku_id,member_coupon_id,
                    product_version,status,created_at,updated_at)
                VALUES (10,1,3,4000,4000,100,'A',1,'PAID',now(),now()),
                       (20,1,1,1000,0,200,'B',1,'PAID',now(),now())
                """);
        jdbc.update(
                """
                INSERT INTO sku(sku_id,product_id,seller_id,price,available,reserved,is_sale_ended,created_at,updated_at)
                VALUES (100,1,'3f2a1c00-0000-4000-8000-000000000001',4000,0,0,false,now(),now()),(200,2,'3f2a1c00-0000-4000-8000-000000000002',1000,0,0,false,now(),now())
                """);
        jdbc.update(
                """
                INSERT INTO member_coupon(id,coupon_id,member_id,status,created_at,updated_at)
                VALUES ('A','def-a',?,'USED',now(),now()),('B','def-b',?,'USED',now(),now())
                """,
                memberId.toString(),
                memberId.toString());
    }

    private RefundCommand command(String key, RefundCommand.Item... items) {
        return new RefundCommand(memberId, "ord", key, List.of(items));
    }

    private RefundCommand.Item item(long id, int quantity) {
        return new RefundCommand.Item(id, quantity);
    }

    @Test
    @DisplayName("두 요청이 두 장씩 동시에 신청하면 하나만 접수한다")
    void concurrentDifferentKeys() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CyclicBarrier(2);
            Callable<Boolean> task =
                    () -> {
                        gate.await(10, TimeUnit.SECONDS);
                        try {
                            refunds.requestRefund(
                                    command(UUID.randomUUID().toString(), item(10, 2)));
                            return true;
                        } catch (RefundConflictException ex) {
                            return false;
                        }
                    };
            var first = pool.submit(task);
            var second = pool.submit(task);
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refund_request", Long.class))
                .isEqualTo(1);
        assertThat(refunds.requestRefund(command("last", item(10, 1))).amount()).isEqualTo(2666);
    }

    @Test
    @DisplayName("같은 키는 입력 순서와 환불 기간에 관계없이 재조회하고 다른 내용은 거절한다")
    void replaysEquivalentSelection() {
        var first = refunds.requestRefund(command("same", item(10, 1), item(20, 1)));
        paidAgo("168 hours");
        assertThat(refunds.requestRefund(command("same", item(20, 1), item(10, 1))))
                .isEqualTo(first);
        assertThatThrownBy(() -> refunds.requestRefund(command("same", item(10, 2))))
                .isInstanceOf(RefundConflictException.class);
        assertThatThrownBy(() -> refunds.requestRefund(command("late", item(10, 1))))
                .isInstanceOf(RefundConflictException.class);
        assertThat(refundRequests()).hasSize(1);
    }

    @Test
    @DisplayName("뒤 품목에서 잔량을 초과하면 앞 품목과 요청 전체가 롤백된다")
    void rollsBackPartialSelection() {
        assertThatThrownBy(
                        () -> refunds.requestRefund(command("invalid", item(10, 1), item(20, 2))))
                .isInstanceOf(RefundConflictException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refund_request", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refund_item", Long.class)).isZero();
    }

    private void apply(RefundReceipt receipt, RefundStatus status) {
        refunds.applyPaymentResult(
                new RefundPaymentResult(
                        receipt.requestId(),
                        "ord",
                        status,
                        status == RefundStatus.SUCCEEDED ? receipt.amount() : 0));
    }

    private void paidAgo(String interval) {
        jdbc.update("UPDATE orders SET paid_at = clock_timestamp() - interval '" + interval + "'");
    }

    private List<String> refundRequests() {
        return jdbc.queryForList(
                "SELECT payload FROM event_outbox WHERE topic='commerce.refund.requests.v1' AND message_key='ord'",
                String.class);
    }

    private String coupon(String id) {
        return jdbc.queryForObject("SELECT status FROM member_coupon WHERE id=?", String.class, id);
    }

    private int available(long skuId) {
        return jdbc.queryForObject(
                "SELECT available FROM sku WHERE sku_id=?", Integer.class, skuId);
    }

    @Test
    @DisplayName("품목 전량 성공에 쿠폰을 복원하고 이전 성공 재전달은 재사용한 쿠폰과 재고를 보존한다")
    void restoresOnlyTheCompletedItem() {
        var two = refunds.requestRefund(command("two", item(10, 2)));
        var last = refunds.requestRefund(command("last", item(10, 1)));
        apply(two, RefundStatus.SUCCEEDED);
        assertThat(available(100)).isEqualTo(2);
        assertThat(coupon("A")).isEqualTo("USED");
        apply(last, RefundStatus.SUCCEEDED);
        assertThat(coupon("A")).isEqualTo("AVAILABLE");
        assertThat(coupon("B")).isEqualTo("USED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT discount_amount FROM order_item WHERE id=10", Long.class))
                .isEqualTo(4000);
        // 다른 원주문에서 A를 다시 사용한 뒤 과거 결과를 전달한다.
        jdbc.update(
                """
                INSERT INTO orders(id,member_id,order_number,request_key,is_cart_order,status,total_amount,discount_amount,expires_at,paid_at,created_at,updated_at)
                SELECT 2,member_id,'new-order','new-key',false,'PAID',total_amount,discount_amount,expires_at,now(),now(),now() FROM orders WHERE id=1
                """);
        jdbc.update(
                """
                INSERT INTO order_item(id,order_id,quantity,unit_price,discount_amount,sku_id,member_coupon_id,product_version,status,created_at,updated_at)
                VALUES (30,2,1,4000,1000,100,'A',1,'PAID',now(),now())
                """);
        jdbc.update("UPDATE member_coupon SET status='USED' WHERE id='A'");
        apply(last, RefundStatus.SUCCEEDED);
        apply(two, RefundStatus.SUCCEEDED);
        assertThat(available(100)).isEqualTo(3);
        assertThat(coupon("A")).isEqualTo("USED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT member_coupon_id FROM order_item WHERE id=30",
                                String.class))
                .isEqualTo("A");
        apply(refunds.requestRefund(command("hat", item(20, 1))), RefundStatus.SUCCEEDED);
        assertThat(coupon("B")).isEqualTo("AVAILABLE");
    }

    @Test
    @DisplayName("[ORD-EVENT-02] 환불 성공을 처음 반영할 때만 OrderRefunded를 남기고 같은 결과가 다시 와도 늘지 않는다")
    void recordsRefundedEventOnce() {
        var receipt = refunds.requestRefund(command("once", item(10, 1)));
        apply(receipt, RefundStatus.SUCCEEDED);
        apply(receipt, RefundStatus.SUCCEEDED);
        assertThat(
                        jdbc.queryForList(
                                "SELECT event_type FROM event_outbox WHERE topic='commerce.orders.v1' AND message_key='order:1'",
                                String.class))
                .containsExactly("OrderRefunded");
    }

    @Test
    @DisplayName("결과를 기다리는 동안 점유를 유지하고 확정 실패 뒤에는 실패한 수량과 금액만 풀린다")
    void holdsUntilFinalFailure() {
        var two = refunds.requestRefund(command("two", item(10, 2)));
        assertThatThrownBy(() -> refunds.requestRefund(command("extra", item(10, 2))))
                .isInstanceOf(RefundConflictException.class);
        var last = refunds.requestRefund(command("last", item(10, 1)));
        apply(last, RefundStatus.SUCCEEDED);
        apply(two, RefundStatus.FAILED);
        assertThat(refunds.requestRefund(command("retry", item(10, 2))).amount()).isEqualTo(5334);
        assertThat(last.amount()).isEqualTo(2666);
        assertThat(available(100)).isEqualTo(1);
    }

    @Test
    @DisplayName("쿠폰 복원 실패 시 성공 기록과 재고도 롤백되고 재처리로 한 번만 복원한다")
    void rollsBackSuccessAndRestock() {
        var receipt = refunds.requestRefund(command("all", item(10, 3)));
        jdbc.update("UPDATE member_coupon SET status='RESERVED' WHERE id='A'");
        assertThatThrownBy(() -> apply(receipt, RefundStatus.SUCCEEDED))
                .isInstanceOf(
                        com.shoppinglive.commercecore.coupon.exception.InvalidCouponException
                                .class);
        assertThat(available(100)).isZero();
        assertThat(refunds.requestRefund(command("all", item(10, 3))).status())
                .isEqualTo(RefundStatus.PENDING);
        jdbc.update("UPDATE member_coupon SET status='USED' WHERE id='A'");
        apply(receipt, RefundStatus.SUCCEEDED);
        apply(receipt, RefundStatus.SUCCEEDED);
        assertThat(available(100)).isEqualTo(3);
    }

    @Test
    @DisplayName("서로 다른 성공 결과가 동시에 도착해도 품목 성공 누계와 복원이 정확하다")
    void serializesSuccessfulResults() throws Exception {
        var first = refunds.requestRefund(command("first", item(10, 2)));
        var second = refunds.requestRefund(command("second", item(10, 1)));
        race(
                () -> {
                    apply(first, RefundStatus.SUCCEEDED);
                    return true;
                },
                () -> {
                    apply(second, RefundStatus.SUCCEEDED);
                    return true;
                });
        assertThat(available(100)).isEqualTo(3);
        assertThat(coupon("A")).isEqualTo("AVAILABLE");
    }

    @Test
    @DisplayName("역순 품목으로 같은 키를 동시에 보내도 접수와 전송 기록은 한 번이다")
    void concurrentReplays() throws Exception {
        var receipts =
                race(
                        () -> refunds.requestRefund(command("same", item(10, 1), item(20, 1))),
                        () -> refunds.requestRefund(command("same", item(20, 1), item(10, 1))));
        assertThat(receipts.getFirst()).isEqualTo(receipts.getLast());
        assertThat(refundRequests()).hasSize(1);
    }

    @Test
    @DisplayName("주문번호나 금액이 다르거나 이미 확정된 결과와 반대면 아무것도 바꾸지 않고 거절한다")
    void rejectsConflictingResult() {
        RefundReceipt receipt = refunds.requestRefund(command("one", item(10, 1)));
        long requestId = receipt.requestId();
        long amount = receipt.amount();
        for (RefundPaymentResult mismatched :
                List.of(
                        new RefundPaymentResult(requestId, "other", RefundStatus.SUCCEEDED, amount),
                        new RefundPaymentResult(requestId, "ord", RefundStatus.SUCCEEDED, 1),
                        new RefundPaymentResult(requestId, "ord", RefundStatus.FAILED, amount),
                        new RefundPaymentResult(
                                requestId + 1, "ord", RefundStatus.SUCCEEDED, amount))) {
            assertThatThrownBy(() -> refunds.applyPaymentResult(mismatched))
                    .isInstanceOf(RefundConflictException.class);
        }
        assertThat(available(100)).isZero();
        apply(receipt, RefundStatus.SUCCEEDED);
        assertThatThrownBy(() -> apply(receipt, RefundStatus.FAILED))
                .isInstanceOf(RefundConflictException.class);
        assertThat(available(100)).isEqualTo(1);

        RefundReceipt failed = refunds.requestRefund(command("two", item(10, 1)));
        apply(failed, RefundStatus.FAILED);
        apply(failed, RefundStatus.FAILED);
        assertThatThrownBy(() -> apply(failed, RefundStatus.SUCCEEDED))
                .isInstanceOf(RefundConflictException.class);
        assertThat(available(100)).isEqualTo(1);
    }

    @Test
    @DisplayName("결제 확정 뒤 168시간 직전까지 접수하고 168시간이 되면 거절한다")
    void acceptsRefundWithinPeriod() {
        paidAgo("167 hours 59 minutes 50 seconds");
        assertThat(refunds.requestRefund(command("in-time", item(10, 1))).amount()).isEqualTo(2667);
        paidAgo("168 hours");
        assertThatThrownBy(() -> refunds.requestRefund(command("late", item(10, 1))))
                .isInstanceOf(RefundConflictException.class)
                .hasMessage("환불 접수 가능 기간이 아닙니다.");
    }

    @Test
    @DisplayName("환불 요청에는 주문번호와 판매자별 금액만 싣고 0원 판매자도 포함한다")
    void sendsSellerAmountsIncludingZero() throws Exception {
        jdbc.update("UPDATE order_item SET discount_amount=1000 WHERE id=20");
        RefundReceipt receipt = refunds.requestRefund(command("both", item(10, 1), item(20, 1)));
        JsonNode event = objectMapper.readTree(refundRequests().getFirst());
        JsonNode request = event.path("payload");
        assertThat(event.path("eventType").asText()).isEqualTo("RefundRequested");
        assertThat(event.path("aggregateId").asText()).isEqualTo("ord");
        assertThat(request.path("refundRequestId").asText())
                .isEqualTo("refund-ord-" + receipt.requestId());
        assertThat(request.path("orderRef").asText()).isEqualTo("ord");
        assertThat(request.path("purpose").asText()).isEqualTo("USER_REFUND");
        assertThat(request.path("reason").asText()).isEqualTo("CUSTOMER_REQUEST");
        assertThat(request.path("currency").asText()).isEqualTo("KRW");
        assertThat(request.path("amount").asLong()).isEqualTo(2667);
        assertThat(request.path("items").toString())
                .isEqualTo(
                        "[{\"sellerId\":\"3f2a1c00-0000-4000-8000-000000000001\",\"amount\":2667},"
                                + "{\"sellerId\":\"3f2a1c00-0000-4000-8000-000000000002\",\"amount\":0}]");
        assertThat(Instant.parse(request.path("requestedAt").asText())).isNotNull();
        assertThat(request).hasSize(8);
    }

    /** 판매자 1은 품목 10·30, 판매자 2는 품목 20을 가진 배송비 6,000원 주문으로 바꾼다. */
    private void withShipping() {
        jdbc.update("UPDATE orders SET shipping_fee=6000");
        jdbc.update("UPDATE order_item SET quantity=1, unit_price=1000, discount_amount=0");
        jdbc.update(
                "INSERT INTO order_item(id,order_id,quantity,unit_price,discount_amount,sku_id,product_version,status,created_at,updated_at) VALUES (30,1,1,1000,0,101,1,'PAID',now(),now())");
        jdbc.update(
                "INSERT INTO sku(sku_id,product_id,seller_id,price,available,reserved,is_sale_ended,created_at,updated_at) VALUES (101,3,'3f2a1c00-0000-4000-8000-000000000001',1000,0,0,false,now(),now())");
    }

    private long shippingTotal() {
        return jdbc.queryForObject(
                "SELECT coalesce(sum(shipping_amount),0) FROM refund_item i JOIN refund_request r ON r.id=i.refund_request_id WHERE r.status IN ('PENDING','SUCCEEDED')",
                Long.class);
    }

    @Test
    @DisplayName("일부 품목만 환불하면 배송비를 넣지 않고 판매자의 마지막 품목을 환불하는 요청에 한 번만 넣는다")
    void includesShippingWithLastItemOnce() throws Exception {
        withShipping();
        assertThat(refunds.requestRefund(command("a", item(10, 1))).amount()).isEqualTo(1000);
        assertThat(shippingTotal()).isZero();
        var last = refunds.requestRefund(command("b", item(30, 1)));
        assertThat(last.amount()).isEqualTo(4000);
        assertThat(last.shippingAmount()).isEqualTo(3000);
        assertThat(shippingTotal()).isEqualTo(3000);
        var other = refunds.requestRefund(command("c", item(20, 1)));
        assertThat(other.amount()).isEqualTo(4000);
        assertThat(shippingTotal()).isEqualTo(6000);
        apply(last, RefundStatus.SUCCEEDED);
        apply(other, RefundStatus.SUCCEEDED);
        List<Long> shippingAmounts = new ArrayList<>();
        for (String payload :
                jdbc.queryForList(
                        "SELECT payload FROM event_outbox WHERE event_type='OrderRefunded'",
                        String.class)) {
            shippingAmounts.add(
                    objectMapper.readTree(payload).at("/payload/refund/shippingAmount").asLong(-1));
        }
        assertThat(shippingAmounts).containsExactlyInAnyOrder(3000L, 3000L);
    }

    @Test
    @DisplayName("한 요청에 두 판매자의 전체 품목이 섞여도 판매자마다 배송비를 한 번씩 넣고 판매자별 금액에 더한다")
    void includesShippingPerSellerInOneRequest() throws Exception {
        withShipping();
        var receipt = refunds.requestRefund(command("all", item(10, 1), item(20, 1), item(30, 1)));
        assertThat(receipt.amount()).isEqualTo(9000);
        assertThat(shippingTotal()).isEqualTo(6000);
        JsonNode items =
                objectMapper.readTree(refundRequests().getFirst()).path("payload").path("items");
        assertThat(items.get(0).path("amount").asLong()).isEqualTo(5000);
        assertThat(items.get(1).path("amount").asLong()).isEqualTo(4000);
    }

    @Test
    @DisplayName("같은 판매자의 나머지 품목을 동시에 전부 환불해도 배송비는 정확히 한 번이다")
    void concurrentFullRefundsIncludeShippingOnce() throws Exception {
        withShipping();
        var receipts =
                race(
                        () -> refunds.requestRefund(command("left", item(10, 1))),
                        () -> refunds.requestRefund(command("right", item(30, 1))));
        assertThat(receipts)
                .extracting(RefundReceipt::amount)
                .containsExactlyInAnyOrder(1000L, 4000L);
        assertThat(shippingTotal()).isEqualTo(3000);
    }

    @Test
    @DisplayName("배송비를 포함한 환불이 실패하면 다음 전체 환불에 배송비를 다시 넣는다")
    void reincludesShippingAfterFailure() {
        withShipping();
        var failed = refunds.requestRefund(command("first", item(10, 1), item(30, 1)));
        assertThat(failed.amount()).isEqualTo(5000);
        apply(failed, RefundStatus.FAILED);
        assertThat(shippingTotal()).isZero();
        var retry = refunds.requestRefund(command("second", item(10, 1), item(30, 1)));
        assertThat(retry.amount()).isEqualTo(5000);
        assertThat(shippingTotal()).isEqualTo(3000);
        apply(retry, RefundStatus.SUCCEEDED);
    }

    @Test
    @DisplayName("0원 품목만 환불해도 요청을 보내고 성공하면 재고와 쿠폰을 돌려놓는다")
    void refundsOnlyZeroAmountItem() {
        jdbc.update("UPDATE order_item SET discount_amount=1000 WHERE id=20");
        RefundReceipt receipt = refunds.requestRefund(command("free", item(20, 1)));
        assertThat(receipt.amount()).isZero();
        assertThat(refundRequests()).hasSize(1);
        apply(receipt, RefundStatus.SUCCEEDED);
        assertThat(available(200)).isEqualTo(1);
        assertThat(coupon("B")).isEqualTo("AVAILABLE");
    }

    @Test
    @DisplayName("다른 주문이 같은 SKU를 예약하는 동안 환불 결과가 도착해도 예약과 재입고를 모두 반영한다")
    void keepsConcurrentReservationWhenRestocking() throws Exception {
        jdbc.update("UPDATE sku SET available=10 WHERE sku_id=100");
        RefundReceipt receipt = refunds.requestRefund(command("one", item(10, 1)));
        CountDownLatch reserved = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> reservation =
                    pool.submit(
                            () ->
                                    transactions.executeWithoutResult(
                                            tx -> {
                                                skus.reserveForOrder(100, 1);
                                                skuRepository.flush();
                                                reserved.countDown();
                                                await(commit);
                                            }));
            await(reserved);
            Future<?> result = pool.submit(() -> apply(receipt, RefundStatus.SUCCEEDED));
            try {
                awaitBlockedSession();
            } finally {
                commit.countDown();
            }
            reservation.get(10, TimeUnit.SECONDS);
            result.get(10, TimeUnit.SECONDS);
        }
        assertThat(available(100)).isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT reserved FROM sku WHERE sku_id=100", Integer.class))
                .isEqualTo(1);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("상대 작업이 끝나지 않았습니다.");
            }
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }

    /** 환불 결과 반영이 예약 트랜잭션의 SKU 잠금을 기다릴 때까지 기다린다. */
    private void awaitBlockedSession() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (jdbc.queryForObject(
                        "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type='Lock' AND query LIKE '%sku%'",
                        Integer.class)
                == 0) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("SKU 잠금을 기다리는 작업이 없습니다.");
            }
            Thread.sleep(20);
        }
    }

    @Test
    @DisplayName("25시간 넘게 결과가 없는 환불만 건수와 가장 오래된 요청을 로그로 남긴다")
    void warnsOnlyOverduePendingRefunds() {
        RefundReceipt overdue = refunds.requestRefund(command("overdue", item(10, 1)));
        RefundReceipt recent = refunds.requestRefund(command("recent", item(10, 1)));
        RefundReceipt failed = refunds.requestRefund(command("failed", item(10, 1)));
        apply(failed, RefundStatus.FAILED);
        createdAgo(overdue, "25 hours");
        createdAgo(failed, "30 hours");
        createdAgo(recent, "24 hours 59 minutes");
        assertThat(overdueWarnings())
                .containsExactly("환불 결과가 25시간 넘게 오지 않음. 건수=1, 가장 오래된 환불 요청=" + overdue.requestId());
        apply(overdue, RefundStatus.SUCCEEDED);
        assertThat(overdueWarnings()).isEmpty();
    }

    private void createdAgo(RefundReceipt receipt, String interval) {
        jdbc.update(
                "UPDATE refund_request SET created_at = clock_timestamp() - interval '"
                        + interval
                        + "' WHERE id=?",
                receipt.requestId());
    }

    private List<String> overdueWarnings() {
        Logger logger = (Logger) LoggerFactory.getLogger(PendingRefundScheduler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            new PendingRefundScheduler(refundRequests).warnOverdueRefunds();
            return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    @DisplayName("전송 대상 기록에 실패하면 접수 전체가 롤백되고 같은 키로 다시 접수할 수 있다")
    void rollsBackEnqueueFailure() {
        doThrow(new IllegalStateException("전송 대상 기록 실패"))
                .doCallRealMethod()
                .when(outbox)
                .record(anyLong(), eq("ord"), eq(5334L), anyList(), any());
        var cmd = command("retry", item(10, 2));
        assertThatThrownBy(() -> refunds.requestRefund(cmd))
                .isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refund_request", Integer.class))
                .isZero();
        assertThat(refundRequests()).isEmpty();
        assertThat(refunds.requestRefund(cmd).amount()).isEqualTo(5334L);
        assertThat(refundRequests()).hasSize(1);
    }

    @Test
    @DisplayName("서로 다른 품목이 같은 키를 동시에 사용하면 한 요청만 저장한다")
    void rejectsDisjointSameKey() throws Exception {
        var results =
                race(
                        () -> tryRequest(command("same", item(10, 1))),
                        () -> tryRequest(command("same", item(20, 1))));
        assertThat(results).containsExactlyInAnyOrder(true, false);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refund_item", Integer.class)).isOne();
    }

    private boolean tryRequest(RefundCommand command) {
        try {
            refunds.requestRefund(command);
            return true;
        } catch (RefundConflictException conflict) {
            return false;
        }
    }

    @Test
    @DisplayName("서로 다른 키가 역순으로 같은 품목들을 선택해도 두 요청이 잔량 안에서 끝난다")
    void concurrentReverseSelections() throws Exception {
        jdbc.update("UPDATE order_item SET quantity=2 WHERE id=20");
        var receipts =
                race(
                        () -> refunds.requestRefund(command("left", item(10, 1), item(20, 1))),
                        () -> refunds.requestRefund(command("right", item(20, 1), item(10, 1))));
        assertThat(receipts).extracting(RefundReceipt::amount).containsExactly(3667L, 3667L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refund_item", Integer.class))
                .isEqualTo(4);
    }

    @Test
    @Tag("migration")
    @DisplayName("환불 테이블은 논리 참조를 사용하고 회원 키와 요청 품목 쌍을 유일하게 저장한다")
    void verifiesLogicalReferences() {
        var types =
                jdbc.queryForList(
                        """
                SELECT contype::text FROM pg_constraint
                WHERE conrelid IN ('refund_item'::regclass, 'refund_request'::regclass)
                AND contype IN ('f','p','u')
                """,
                        String.class);
        assertThat(types).containsExactlyInAnyOrder("p", "p", "u");
    }

    private <T> List<T> race(Callable<T> left, Callable<T> right) throws Exception {
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first =
                    pool.submit(
                            () -> {
                                gate.await(10, TimeUnit.SECONDS);
                                return left.call();
                            });
            var second =
                    pool.submit(
                            () -> {
                                gate.await(10, TimeUnit.SECONDS);
                                return right.call();
                            });
            return List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        }
    }
}
