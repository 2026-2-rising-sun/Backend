package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.shoppinglive.commercecore.cart.entity.CartItem;
import com.shoppinglive.commercecore.cart.repository.CartItemRepository;
import com.shoppinglive.commercecore.cart.service.CartService;
import com.shoppinglive.commercecore.client.catalog.CatalogClient;
import com.shoppinglive.commercecore.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.client.catalog.ProductVersion;
import com.shoppinglive.commercecore.coupon.dto.*;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.event.CouponInfoOutbox;
import com.shoppinglive.commercecore.coupon.exception.InvalidCouponException;
import com.shoppinglive.commercecore.coupon.repository.CouponDefinitionRepository;
import com.shoppinglive.commercecore.order.dto.CreateOrderCommand;
import com.shoppinglive.commercecore.order.dto.OrderView;
import com.shoppinglive.commercecore.order.dto.SellerAmount;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.event.OrderEventOutbox;
import com.shoppinglive.commercecore.order.event.PaymentCompensationOutbox;
import com.shoppinglive.commercecore.order.exception.OrderNotFoundException;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import com.shoppinglive.commercecore.order.service.OrderPaymentService;
import com.shoppinglive.commercecore.order.service.OrderQueryService;
import com.shoppinglive.commercecore.order.service.OrderRefundService;
import com.shoppinglive.commercecore.order.service.OrderReservationService;
import com.shoppinglive.commercecore.order.service.OrderService;
import com.shoppinglive.commercecore.refund.dto.*;
import com.shoppinglive.commercecore.refund.entity.*;
import com.shoppinglive.commercecore.refund.event.RefundRequestOutbox;
import com.shoppinglive.commercecore.refund.repository.RefundRequestRepository;
import com.shoppinglive.commercecore.refund.service.*;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.event.SkuSnapshotOutbox;
import com.shoppinglive.commercecore.sku.exception.SkuOwnershipConflictException;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.*;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("postgres")
@SpringBootTest(
        classes = CouponPostgresTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.jpa.hibernate.ddl-auto=validate")
class CouponPostgresTest {
    private static final UUID SELLER_ID = UUID.fromString("3f2a1c00-0000-4000-8000-000000000001");
    private static final UUID OTHER_SELLER_ID =
            UUID.fromString("3f2a1c00-0000-4000-8000-000000000002");

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
        DataSourceAutoConfiguration.class,
        JdbcTemplateAutoConfiguration.class,
        HibernateJpaAutoConfiguration.class,
        TransactionAutoConfiguration.class,
        FlywayAutoConfiguration.class
    })
    @EntityScan(
            basePackageClasses = {
                CartItem.class,
                CouponDefinition.class,
                Order.class,
                Sku.class,
                RefundRequest.class
            })
    @EnableJpaRepositories(
            basePackageClasses = {
                CartItemRepository.class,
                CouponDefinitionRepository.class,
                OrderRepository.class,
                SkuRepository.class,
                RefundRequestRepository.class
            })
    @Import({
        CartService.class,
        OrderQueryService.class,
        CouponRegistrationService.class,
        CouponClaimService.class,
        CouponRedemptionService.class,
        SkuService.class,
        OrderService.class,
        OrderRefundService.class,
        OrderPaymentService.class,
        OrderReservationService.class,
        RefundService.class
    })
    static class Config {}

    @MockitoBean SkuSnapshotOutbox skuOutbox;
    @MockitoBean CouponInfoOutbox couponOutbox;
    @MockitoBean PaymentCompensationOutbox compensationOutbox;
    @MockitoBean OrderEventOutbox orderEventOutbox;
    @Autowired CartService cart;
    @Autowired OrderQueryService orderQueries;
    final UUID buyerId = UUID.randomUUID();
    @MockitoBean CatalogClient catalog;
    @Autowired OrderService orders;
    private static final String SCHEMA =
            "coupon_test_" + UUID.randomUUID().toString().replace("-", "");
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
    static void cleanup() throws Exception {
        try (var connection = DriverManager.getConnection(URL, USER, PASSWORD);
                var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Autowired CouponRegistrationService registration;
    @Autowired SkuService skus;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;

    private String register(int limit, Long... ids) {
        var now = Instant.now();
        return registration.registerCoupon(
                SELLER_ID,
                new RegisterCouponRequest(
                        "할인",
                        2000,
                        limit,
                        now.minusSeconds(60),
                        now.plusSeconds(3600),
                        now.plusSeconds(7200),
                        List.of(ids)));
    }

    @BeforeEach
    void activeSkus() {
        skus.registerSku(1, 100, SELLER_ID, 4000, 100);
        skus.registerSku(2, 200, SELLER_ID, 1200, 100);
        skus.registerSku(3, 300, OTHER_SELLER_ID, 1000, 100);
        when(catalog.findProducts(anyList()))
                .thenAnswer(
                        invocation -> {
                            List<ProductVersion> requested = invocation.getArgument(0);
                            return requested.stream()
                                    .collect(
                                            Collectors.toMap(
                                                    Function.identity(),
                                                    product ->
                                                            new ProductDisplay(
                                                                    product.skuId(),
                                                                    product.version(),
                                                                    "상품",
                                                                    "image",
                                                                    true,
                                                                    List.of(),
                                                                    null,
                                                                    null)));
                        });
    }

    @Test
    @DisplayName("대상 SKU를 모두 검증한 뒤 쿠폰과 대상을 등록한다")
    void registersOnlyOwnedTargets() {
        String id = register(5, 1L, 2L);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from coupon_target where coupon_id=?",
                                Integer.class,
                                id))
                .isEqualTo(2);
        int before = jdbc.queryForObject("select count(*) from coupon_definition", Integer.class);
        assertThatThrownBy(() -> register(5, 1L, 3L))
                .isInstanceOf(SkuOwnershipConflictException.class);
        assertThat(jdbc.queryForObject("select count(*) from coupon_definition", Integer.class))
                .isEqualTo(before);
    }

    @Autowired CouponClaimService claims;

    @Test
    @DisplayName("발급 한도 마지막 한 장은 한 회원만 받고 재요청은 기존 발급분을 반환한다")
    void issuesLastCouponOnce() throws Exception {
        String id = register(1, 1L);
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var attempts =
                    List.of(buyerId, UUID.randomUUID()).stream()
                            .map(
                                    member ->
                                            pool.submit(
                                                    () -> {
                                                        start.await(5, TimeUnit.SECONDS);
                                                        try {
                                                            claims.claim(member, id);
                                                            return member;
                                                        } catch (InvalidCouponException exhausted) {
                                                            return null;
                                                        }
                                                    }))
                            .toList();
            var winners = new ArrayList<UUID>();
            for (var attempt : attempts) {
                UUID member = attempt.get(10, TimeUnit.SECONDS);
                if (member != null) {
                    winners.add(member);
                }
            }
            assertThat(winners).hasSize(1);
            var retry = claims.claim(winners.getFirst(), id);
            assertThat(retry.created()).isFalse();
            assertThat(
                            jdbc.queryForList(
                                    "select id from member_coupon where coupon_id=?",
                                    String.class,
                                    id))
                    .containsExactly(retry.memberCouponId());
            assertThat(
                            jdbc.queryForObject(
                                    "select issued_count from coupon_definition where coupon_id=?",
                                    Integer.class,
                                    id))
                    .isOne();
        }
    }

    @Autowired CouponRedemptionService redemption;

    private CouponItemSelection shirt(String id) {
        return new CouponItemSelection(10, 1, 4000, 3, id);
    }

    private CouponItemSelection hat(String id) {
        return new CouponItemSelection(20, 2, 1200, 1, id);
    }

    private String claimFor(long skuId) {
        return claims.claim(buyerId, register(1, skuId)).memberCouponId();
    }

    private String status(String id) {
        return jdbc.queryForObject("select status from member_coupon where id=?", String.class, id);
    }

    @Test
    @DisplayName("품목별 한 장을 예약하고 품목 금액을 한도로 할인한다")
    void reservesAndConfirmsTwoItems() {
        String a = claimFor(1), b = claimFor(2);
        var items = List.of(shirt(a), hat(b));
        var discounts = redemption.preview(buyerId, items, Instant.now());
        assertThat(discounts)
                .extracting(CouponItemDiscount::discountAmount)
                .containsExactly(2000L, 1200L);
        assertThat(status(a)).isEqualTo("AVAILABLE");
        tx.executeWithoutResult(
                s ->
                        assertThat(redemption.reserve(buyerId, items, Instant.now()))
                                .isEqualTo(discounts));
        tx.executeWithoutResult(s -> redemption.confirmUse(buyerId, List.of(a, b)));
        assertThat(status(a)).isEqualTo("USED");
        assertThat(status(b)).isEqualTo("USED");
    }

    @Test
    @DisplayName("두 번째 품목의 대상 검증이 실패하면 첫 쿠폰 예약도 롤백한다")
    void rollsBackBothSelections() {
        String a = claimFor(1), b = claimFor(1);
        assertThatThrownBy(
                        () ->
                                tx.executeWithoutResult(
                                        s ->
                                                redemption.reserve(
                                                        buyerId,
                                                        List.of(shirt(a), hat(b)),
                                                        Instant.now())))
                .isInstanceOf(InvalidCouponException.class);
        assertThat(status(a)).isEqualTo("AVAILABLE");
        assertThat(status(b)).isEqualTo("AVAILABLE");
        assertThatThrownBy(
                        () -> redemption.preview(buyerId, List.of(shirt(a), hat(a)), Instant.now()))
                .isInstanceOf(InvalidCouponException.class);
        assertThatThrownBy(
                        () ->
                                redemption.preview(
                                        UUID.randomUUID(), List.of(shirt(a)), Instant.now()))
                .isInstanceOf(InvalidCouponException.class);
    }

    @Test
    @DisplayName("동일 발급 쿠폰은 한 주문만 예약하고 해제 뒤 다시 예약할 수 있다")
    void competesForReservation() throws Exception {
        String a = claimFor(1);
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> request =
                    () -> {
                        start.await(5, TimeUnit.SECONDS);
                        try {
                            tx.executeWithoutResult(
                                    s ->
                                            redemption.reserve(
                                                    buyerId, List.of(shirt(a)), Instant.now()));
                            return true;
                        } catch (InvalidCouponException conflict) {
                            return false;
                        }
                    };
            var first = pool.submit(request);
            var second = pool.submit(request);
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        tx.executeWithoutResult(s -> redemption.release(buyerId, List.of(a)));
        assertThat(status(a)).isEqualTo("AVAILABLE");
        tx.executeWithoutResult(s -> redemption.reserve(buyerId, List.of(shirt(a)), Instant.now()));
        assertThat(status(a)).isEqualTo("RESERVED");
    }

    @Test
    @DisplayName("복원은 선택한 사용 쿠폰만 되돌리며 사용 기한과 발급 누계를 보존한다")
    void restoresOnlySelectedCoupon() {
        String a = claimFor(1), b = claimFor(2);
        var originalExpiry = expiry(a);
        tx.executeWithoutResult(
                s -> {
                    redemption.reserve(buyerId, List.of(shirt(a), hat(b)), Instant.now());
                    redemption.confirmUse(buyerId, List.of(a, b));
                });
        tx.executeWithoutResult(s -> redemption.restore(buyerId, List.of(a)));
        assertThat(status(a)).isEqualTo("AVAILABLE");
        assertThat(status(b)).isEqualTo("USED");
        assertThat(expiry(a)).isEqualTo(originalExpiry);
        assertThat(
                        jdbc.queryForObject(
                                "select issued_count from coupon_definition where coupon_id=(select coupon_id from member_coupon where id=?)",
                                Integer.class,
                                a))
                .isOne();
        tx.executeWithoutResult(s -> redemption.reserve(buyerId, List.of(shirt(a)), Instant.now()));
        tx.executeWithoutResult(s -> redemption.restore(buyerId, List.of(b)));
        assertThat(status(a)).isEqualTo("RESERVED");
        assertThat(status(b)).isEqualTo("AVAILABLE");
    }

    private Instant expiry(String id) {
        return jdbc.queryForObject(
                        "select d.expires_at from coupon_definition d join member_coupon m on m.coupon_id=d.coupon_id where m.id=?",
                        java.sql.Timestamp.class,
                        id)
                .toInstant();
    }

    @Test
    @DisplayName("복원 도중 실패하면 이미 복원한 쿠폰도 사용 상태로 롤백한다")
    void rollsBackRestoration() {
        String a = claimFor(1);
        tx.executeWithoutResult(
                s -> {
                    redemption.reserve(buyerId, List.of(shirt(a)), Instant.now());
                    redemption.confirmUse(buyerId, List.of(a));
                });
        assertThatThrownBy(
                        () ->
                                tx.executeWithoutResult(
                                        s -> {
                                            redemption.restore(buyerId, List.of(a));
                                            throw new IllegalStateException("품목 연결 해제 실패");
                                        }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(status(a)).isEqualTo("USED");
    }

    @Test
    @DisplayName("호출자 트랜잭션 없이 쿠폰 상태를 변경할 수 없다")
    void requiresCallerTransaction() {
        assertThatThrownBy(() -> redemption.restore(buyerId, List.of()))
                .isInstanceOf(
                        org.springframework.transaction.IllegalTransactionStateException.class);
    }

    @Test
    @DisplayName("주문서를 만들 때 두 번째 쿠폰의 대상 SKU가 아니면 주문서를 저장하지 않고 쿠폰을 그대로 둔다")
    void rejectsDraftWithCouponForOtherSku() {
        UUID member = UUID.randomUUID();
        String a = claims.claim(member, register(1, 1L)).memberCouponId();
        String wrong = claims.claim(member, register(1, 1L)).memberCouponId();
        var lines =
                List.of(
                        new CreateOrderCommand.Item(1, 1, 3, a),
                        new CreateOrderCommand.Item(2, 1, 1, wrong));
        assertThatThrownBy(
                        () ->
                                orders.createOrder(
                                        new CreateOrderCommand(member, "key", false, lines)))
                .isInstanceOf(InvalidCouponException.class)
                .hasMessage("쿠폰 적용 대상 SKU가 아닙니다.");
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from orders where member_id=?",
                                Integer.class,
                                member.toString()))
                .isZero();
        assertThat(status(a)).isEqualTo("AVAILABLE");
        assertThat(status(wrong)).isEqualTo("AVAILABLE");
    }

    private OrderView order(
            UUID member, List<CouponItemSelection> selections, long expectedAmount) {
        var lines =
                selections.stream()
                        .map(
                                item ->
                                        new CreateOrderCommand.Item(
                                                item.skuId(),
                                                1,
                                                item.quantity(),
                                                item.memberCouponId()))
                        .toList();
        OrderView draft =
                orders.createOrder(
                        new CreateOrderCommand(member, UUID.randomUUID().toString(), false, lines));
        orderPayments.startPayment(member, draft.orderNumber(), expectedAmount);
        return orderQueries.getOrder(member, draft.orderNumber());
    }

    @Autowired OrderPaymentService orderPayments;
    @Autowired RefundService refunds;
    @MockitoBean RefundRequestOutbox refundOutbox;

    @Test
    @DisplayName("품목 전량 환불 뒤 새 주문에서 예약·사용한 쿠폰은 이전 성공 재수신에도 유지된다")
    void keepsNewOrderLinkAfterReplayedRefund() {
        UUID member = UUID.randomUUID();
        String a = claims.claim(member, register(1, 1L)).memberCouponId();
        String b = claims.claim(member, register(1, 2L)).memberCouponId();
        var original = order(member, List.of(shirt(a), hat(b)), 13000);
        orderPayments.startApproval(member, original.orderNumber());
        orderPayments.confirmApproval(original.id());
        orderPayments.confirmApproval(original.id());
        long shirtItem = original.items().getFirst().id();
        long hatItem = original.items().getLast().id();
        refunds.applyPaymentResult(success(member, original, shirtItem, 2));
        assertThat(status(a)).isEqualTo("USED");
        var lastShirt = success(member, original, shirtItem, 1);
        refunds.applyPaymentResult(lastShirt);
        assertThat(status(a)).isEqualTo("AVAILABLE");
        assertThat(link(shirtItem)).isNull();
        assertThat(link(hatItem)).isEqualTo(b);
        assertThat(status(b)).isEqualTo("USED");
        assertThat(
                        jdbc.queryForObject(
                                "select discount_amount from order_item where id=?",
                                Long.class,
                                shirtItem))
                .isEqualTo(2000L);

        var next = order(member, List.of(shirt(a)), 13000);
        refunds.applyPaymentResult(lastShirt);
        assertThat(status(a)).isEqualTo("RESERVED");
        assertThat(link(next.items().getFirst().id())).isEqualTo(a);
        orderPayments.startApproval(member, next.orderNumber());
        orderPayments.confirmApproval(next.id());
        refunds.applyPaymentResult(lastShirt);
        assertThat(status(a)).isEqualTo("USED");
        assertThat(link(next.items().getFirst().id())).isEqualTo(a);
        refunds.applyPaymentResult(success(member, original, hatItem, 1));
        assertThat(status(b)).isEqualTo("AVAILABLE");
        assertThat(link(hatItem)).isNull();
    }

    @Test
    @DisplayName("같은 쿠폰을 두 주문서에서 골라도 먼저 결제하기를 누른 주문만 예약한다")
    void reservesSharedCouponForOneOrder() {
        UUID member = UUID.randomUUID();
        String coupon = claims.claim(member, register(1, 1L)).memberCouponId();
        var line = new CreateOrderCommand.Item(1, 1, 1, coupon);
        var first = orders.createOrder(new CreateOrderCommand(member, "a", false, List.of(line)));
        var second = orders.createOrder(new CreateOrderCommand(member, "b", false, List.of(line)));
        assertThat(status(coupon)).isEqualTo("AVAILABLE");
        long stock = skus.getSellerSku(1, SELLER_ID).available();

        orderPayments.startPayment(member, first.orderNumber(), 5000);
        assertThatThrownBy(() -> orderPayments.startPayment(member, second.orderNumber(), 5000))
                .isInstanceOf(InvalidCouponException.class);
        assertThat(status(coupon)).isEqualTo("RESERVED");
        assertThat(skus.getSellerSku(1, SELLER_ID).available()).isEqualTo(stock - 1);

        var changed =
                orders.changeItems(
                        member,
                        first.orderNumber(),
                        List.of(new CreateOrderCommand.Item(1, 1, 1, null)));
        assertThat(changed.status()).isEqualTo(Order.Status.DRAFT);
        assertThat(changed.discountAmount()).isZero();
        assertThat(status(coupon)).isEqualTo("AVAILABLE");
        orderPayments.startPayment(member, second.orderNumber(), 5000);
        assertThat(status(coupon)).isEqualTo("RESERVED");
    }

    @Test
    @DisplayName("소문자 회원 ID 하나로 장바구니 구매와 품목 환불까지 처리하고 다른 회원의 접근을 거절한다")
    void keepsMemberOwnershipThroughCartOrderAndRefund() {
        UUID buyer = buyerId;
        UUID other = UUID.randomUUID();
        String coupon = claims.claim(buyer, register(1, 1L)).memberCouponId();
        var cartItem = cart.addItem(buyer, 1, 1);
        var line = new CreateOrderCommand.Item(1, 1, 1, coupon);
        var command = new CreateOrderCommand(buyer, "checkout", true, List.of(line));
        var order = orders.createOrder(command);
        assertThat(orders.createOrder(command).id()).isEqualTo(order.id());
        assertThat(orderQueries.getOrder(buyer, order.orderNumber()).id()).isEqualTo(order.id());
        assertThatThrownBy(() -> orderQueries.getOrder(other, order.orderNumber()))
                .isInstanceOf(OrderNotFoundException.class);
        assertThat(cart.listItems(buyer)).containsExactly(cartItem);
        assertThat(cart.listItems(other)).isEmpty();

        orderPayments.startPayment(buyer, order.orderNumber(), 5000);
        orderPayments.startApproval(buyer, order.orderNumber());
        orderPayments.confirmApproval(order.id());
        assertThat(cart.listItems(buyer)).isEmpty();
        assertThat(status(coupon)).isEqualTo("USED");

        var item = new RefundCommand.Item(order.items().getFirst().id(), 1);
        assertThatThrownBy(
                        () ->
                                refunds.requestRefund(
                                        new RefundCommand(
                                                other,
                                                order.orderNumber(),
                                                "refund",
                                                List.of(item))))
                .isInstanceOf(OrderNotFoundException.class);
        var refund = new RefundCommand(buyer, order.orderNumber(), "refund", List.of(item));
        var receipt = refunds.requestRefund(refund);
        assertThat(refunds.requestRefund(refund)).isEqualTo(receipt);
        refunds.applyPaymentResult(
                new RefundPaymentResult(
                        receipt.requestId(),
                        order.orderNumber(),
                        RefundStatus.SUCCEEDED,
                        receipt.amount()));
        assertThat(status(coupon)).isEqualTo("AVAILABLE");
        verify(refundOutbox)
                .record(
                        eq(receipt.requestId()),
                        eq(order.orderNumber()),
                        eq(5000L),
                        eq(List.of(new SellerAmount(SELLER_ID, 5000))),
                        any());
    }

    @Test
    @DisplayName("회원 ID가 없으면 네 도메인 모두 조회나 저장 전에 요청을 거절한다")
    void rejectsMissingMemberAcrossDomains() {
        String rowCounts =
                """
                SELECT (SELECT COUNT(*) FROM cart_item) AS cart_items,
                       (SELECT COUNT(*) FROM orders) AS orders,
                       (SELECT COUNT(*) FROM refund_request) AS refunds
                """;
        var countsBefore = jdbc.queryForMap(rowCounts);
        String definition = register(1, 1L);
        var line = new CreateOrderCommand.Item(1, 1, 1, null);
        var refundItem = new RefundCommand.Item(1, 1);
        for (ThrowingCallable action :
                List.<ThrowingCallable>of(
                        () -> cart.addItem(null, 1, 1),
                        () -> claims.claim(null, definition),
                        () -> redemption.preview(null, List.of(), Instant.now()),
                        () ->
                                orders.createOrder(
                                        new CreateOrderCommand(null, "key", false, List.of(line))),
                        () -> orderQueries.getOrder(null, "order"),
                        () ->
                                refunds.requestRefund(
                                        new RefundCommand(
                                                null, "order", "key", List.of(refundItem))))) {
            assertThatThrownBy(action)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("회원 ID");
        }
        assertThat(jdbc.queryForMap(rowCounts)).isEqualTo(countsBefore);
        assertThat(
                        jdbc.queryForObject(
                                "select issued_count from coupon_definition where coupon_id = ?",
                                Integer.class,
                                definition))
                .isZero();
        verifyNoInteractions(refundOutbox);
    }

    private String link(long itemId) {
        return jdbc.queryForObject(
                "select member_coupon_id from order_item where id=?", String.class, itemId);
    }

    private RefundPaymentResult success(UUID member, OrderView order, long itemId, int quantity) {
        var request =
                refunds.requestRefund(
                        new RefundCommand(
                                member,
                                order.orderNumber(),
                                UUID.randomUUID().toString(),
                                List.of(new RefundCommand.Item(itemId, quantity))));
        return new RefundPaymentResult(
                request.requestId(), order.orderNumber(), RefundStatus.SUCCEEDED, request.amount());
    }

    @Test
    @DisplayName("같은 회원의 동시 발급은 같은 한 장과 한 번의 발급 누계로 끝난다")
    void concurrentClaimsByOneMember() throws Exception {
        String definition = register(5, 1L);
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<CouponClaimResult> claim =
                    () -> {
                        start.await(5, TimeUnit.SECONDS);
                        return claims.claim(buyerId, definition);
                    };
            var first = pool.submit(claim);
            var second = pool.submit(claim);
            var results =
                    List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertThat(results.getFirst().memberCouponId())
                    .isEqualTo(results.getLast().memberCouponId());
            assertThat(results)
                    .extracting(CouponClaimResult::created)
                    .containsExactlyInAnyOrder(true, false);
            assertThat(
                            jdbc.queryForObject(
                                    "select issued_count from coupon_definition where coupon_id=?",
                                    Integer.class,
                                    definition))
                    .isOne();
        }
    }

    @Test
    @DisplayName("같은 품목의 두 환불 성공이 동시에 도착해도 전량 쿠폰 복원과 재입고는 한 번씩 반영된다")
    void appliesConcurrentRefundsOnce() throws Exception {
        UUID member = UUID.randomUUID();
        String a = claims.claim(member, register(1, 1L)).memberCouponId();
        int initialStock = skus.getSellerSku(1, SELLER_ID).available();
        var original = order(member, List.of(shirt(a)), 13000);
        orderPayments.startApproval(member, original.orderNumber());
        orderPayments.confirmApproval(original.id());
        long item = original.items().getFirst().id();
        var two = success(member, original, item, 2);
        var one = success(member, original, item, 1);
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var attempts =
                    List.of(two, one).stream()
                            .map(
                                    result ->
                                            pool.submit(
                                                    () -> {
                                                        start.await(5, TimeUnit.SECONDS);
                                                        refunds.applyPaymentResult(result);
                                                        return true;
                                                    }))
                            .toList();
            for (var attempt : attempts) assertThat(attempt.get(10, TimeUnit.SECONDS)).isTrue();
        }
        refunds.applyPaymentResult(one);
        refunds.applyPaymentResult(two);
        assertThat(status(a)).isEqualTo("AVAILABLE");
        assertThat(link(item)).isNull();
        assertThat(skus.getSellerSku(1, SELLER_ID).available()).isEqualTo(initialStock);
    }

    @Test
    @DisplayName("발급은 시작 시각부터 종료 직전까지, 사용은 만료 직전까지 가능하다")
    void appliesCouponPeriodBoundaries() {
        String coupon = register(5, 1L);
        jdbc.update(
                "update coupon_definition set starts_at=clock_timestamp()+interval '30 minutes' where coupon_id=?",
                coupon);
        assertThatThrownBy(() -> claims.claim(buyerId, coupon))
                .isInstanceOf(InvalidCouponException.class);
        jdbc.update(
                "update coupon_definition set starts_at=clock_timestamp()-interval '1 hour', ends_at=clock_timestamp() where coupon_id=?",
                coupon);
        assertThatThrownBy(() -> claims.claim(buyerId, coupon))
                .isInstanceOf(InvalidCouponException.class);

        String memberCoupon = claimFor(1);
        Instant expiresAt = expiry(memberCoupon);
        List<CouponItemSelection> selections = List.of(shirt(memberCoupon));
        assertThat(redemption.preview(buyerId, selections, expiresAt.minusMillis(1))).hasSize(1);
        assertThatThrownBy(() -> redemption.preview(buyerId, selections, expiresAt))
                .isInstanceOf(InvalidCouponException.class)
                .hasMessage("쿠폰 사용 기간을 확인해 주세요.");
    }
}
