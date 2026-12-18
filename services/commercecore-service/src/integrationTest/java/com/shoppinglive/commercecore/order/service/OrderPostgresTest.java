package com.shoppinglive.commercecore.order.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.cart.dto.CartItemView;
import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.service.CartService;
import com.shoppinglive.commercecore.client.catalog.CatalogClient;
import com.shoppinglive.commercecore.client.catalog.CatalogRequestFailedException;
import com.shoppinglive.commercecore.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.client.catalog.ProductVersion;
import com.shoppinglive.commercecore.coupon.dto.CouponItemDiscount;
import com.shoppinglive.commercecore.coupon.dto.CouponItemSelection;
import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.client.payment.ApprovalResult;
import com.shoppinglive.commercecore.order.client.payment.PaymentClient;
import com.shoppinglive.commercecore.order.dto.ApprovalStart;
import com.shoppinglive.commercecore.order.dto.CreateOrderCommand;
import com.shoppinglive.commercecore.order.dto.OrderApproval;
import com.shoppinglive.commercecore.order.dto.OrderDetail;
import com.shoppinglive.commercecore.order.dto.OrderPayment;
import com.shoppinglive.commercecore.order.dto.OrderView;
import com.shoppinglive.commercecore.order.dto.PaymentWindow;
import com.shoppinglive.commercecore.order.dto.SellerAmount;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderRefundStatus;
import com.shoppinglive.commercecore.order.event.OrderEventOutbox;
import com.shoppinglive.commercecore.order.event.PaymentCompensationOutbox;
import com.shoppinglive.commercecore.order.exception.CartQuantityChangedException;
import com.shoppinglive.commercecore.order.exception.OrderAmountChangedException;
import com.shoppinglive.commercecore.order.exception.OrderNotFoundException;
import com.shoppinglive.commercecore.order.exception.ProductNotOrderableException;
import com.shoppinglive.commercecore.order.exception.ProductVersionNotFoundException;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import com.shoppinglive.commercecore.refund.service.RefundQueryService;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.event.SkuSnapshotOutbox;
import com.shoppinglive.commercecore.sku.exception.InsufficientSkuStockException;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.common.outbox.EventOutbox;
import com.shoppinglive.common.outbox.OutboxMessage;
import com.shoppinglive.common.outbox.OutboxMessageRepository;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;

@Tag("postgres")
@SpringBootTest(
        classes = OrderPostgresTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.jpa.hibernate.ddl-auto=validate")
class OrderPostgresTest {
    private static final UUID SELLER_ID = UUID.fromString("3f2a1c00-0000-4000-8000-000000000001");

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
        DataSourceAutoConfiguration.class,
        JdbcTemplateAutoConfiguration.class,
        HibernateJpaAutoConfiguration.class,
        TransactionAutoConfiguration.class,
        FlywayAutoConfiguration.class,
        JacksonAutoConfiguration.class
    })
    @EntityScan(basePackageClasses = {Order.class, Sku.class, OutboxMessage.class})
    @EnableJpaRepositories(
            basePackageClasses = {
                OrderRepository.class,
                SkuRepository.class,
                OutboxMessageRepository.class
            })
    @Import({
        OrderService.class,
        OrderPaymentService.class,
        OrderReservationService.class,
        OrderCheckoutService.class,
        PaymentCompensationOutbox.class,
        OrderEventOutbox.class,
        EventOutbox.class,
        OrderQueryService.class,
        OrderDetailService.class,
        OrderRefundService.class,
        SkuService.class
    })
    static class Config {}

    static final String SCHEMA = "order_test_" + UUID.randomUUID().toString().replace("-", "");
    static final String URL = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
    static final String USER = System.getenv("COMMERCECORE_TEST_POSTGRES_USER");
    static final String PASSWORD = System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> URL);
        registry.add("spring.datasource.username", () -> USER);
        registry.add("spring.datasource.password", () -> PASSWORD);
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
    }

    @AfterAll
    static void removeSchema() throws Exception {
        try (Connection connection = DriverManager.getConnection(URL, USER, PASSWORD);
                Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        }
    }

    @Autowired OrderService orderService;
    @Autowired OrderPaymentService orderPaymentService;
    @Autowired OrderCheckoutService orderCheckoutService;
    @Autowired ObjectMapper objectMapper;
    @MockitoBean PaymentClient paymentClient;
    @Autowired OrderRepository orderRepository;
    @Autowired OrderQueryService orderQueryService;
    @Autowired OrderRefundService orderRefundService;
    @Autowired SkuService skuService;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired OrderDetailService orderDetailService;
    @MockitoBean CatalogClient catalogClient;
    @MockitoBean SkuSnapshotOutbox outbox;
    @MockitoBean CouponRedemptionService couponRedemptionService;
    @MockitoBean CartService cartService;
    @MockitoBean RefundQueryService refundQueryService;
    final UUID memberId = UUID.randomUUID();
    final String memberCouponId = UUID.randomUUID().toString();
    final long skuId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE - 1);

    @BeforeEach
    void registerSkuAndStubExternalResults() {
        skuService.registerSku(skuId, 8, SELLER_ID, 1000, 10);
        stubCatalogProducts();
        stubCouponDiscount(100);
    }

    /** Catalog에는 버전 7만 있다. */
    private void stubCatalogProducts() {
        when(catalogClient.findProducts(anyList()))
                .thenAnswer(
                        invocation -> {
                            List<ProductVersion> requested = invocation.getArgument(0);
                            return requested.stream()
                                    .filter(product -> product.version() == 7)
                                    .collect(Collectors.toMap(Function.identity(), this::product));
                        });
    }

    private ProductDisplay product(ProductVersion version) {
        return product(version, true);
    }

    private ProductDisplay product(ProductVersion version, boolean orderable) {
        return new ProductDisplay(
                version.skuId(),
                version.version(),
                "반팔 티셔츠",
                "https://cdn/7.png",
                orderable,
                List.of(),
                null,
                null);
    }

    private void stubCouponDiscount(long discountAmount) {
        Answer<List<CouponItemDiscount>> discounts =
                invocation -> {
                    List<CouponItemSelection> selections = invocation.getArgument(1);
                    return selections.stream()
                            .map(
                                    selection ->
                                            new CouponItemDiscount(
                                                    selection.itemId(),
                                                    selection.memberCouponId(),
                                                    discountAmount))
                            .toList();
                };
        when(couponRedemptionService.preview(eq(memberId), anyList(), any())).thenAnswer(discounts);
        when(couponRedemptionService.reserve(eq(memberId), anyList(), any())).thenAnswer(discounts);
    }

    CreateOrderCommand command(int quantity) {
        return new CreateOrderCommand(memberId, "same", false, List.of(item(skuId, quantity)));
    }

    private CreateOrderCommand.Item item(long itemSkuId, int quantity) {
        return new CreateOrderCommand.Item(itemSkuId, 7, quantity, memberCouponId);
    }

    /** 2개를 1,900원에 주문하고 결제하기까지 누른 주문을 만든다. */
    private OrderView pendingOrder() {
        OrderView draft = orderService.createOrder(command(2));
        orderPaymentService.startPayment(memberId, draft.orderNumber(), 4900);
        return findOrder(draft.orderNumber());
    }

    private ApprovalStart startApproval(OrderView order) {
        return orderPaymentService.startApproval(memberId, order.orderNumber());
    }

    private OrderView findOrder(String orderNumber) {
        return orderQueryService.getOrder(memberId, orderNumber);
    }

    private ProductDisplay findProduct(OrderView order) {
        return orderDetailService
                .getOrderDetail(memberId, order.orderNumber())
                .items()
                .getFirst()
                .product();
    }

    private int reserved() {
        return skuService.getSellerSku(skuId, SELLER_ID).reserved();
    }

    private int available() {
        return skuService.getSellerSku(skuId, SELLER_ID).available();
    }

    @Test
    @DisplayName("주문서를 다시 만들거나 동시에 요청해도 한 건만 저장하고 재고와 쿠폰은 예약하지 않는다")
    void createsOneDraftWithoutReservation() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        OrderView first;
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<OrderView> submit =
                    () -> {
                        start.await();
                        return orderService.createOrder(command(2));
                    };
            Future<OrderView> firstRequest = pool.submit(submit);
            Future<OrderView> secondRequest = pool.submit(submit);
            start.countDown();
            first = firstRequest.get(10, TimeUnit.SECONDS);
            assertThat(secondRequest.get(10, TimeUnit.SECONDS)).isEqualTo(first);
        }
        assertThat(orderService.createOrder(command(3))).isEqualTo(first);
        assertThat(
                        orderService.createOrder(
                                new CreateOrderCommand(memberId, "same", false, List.of())))
                .isEqualTo(first);
        assertThat(first.status()).isEqualTo(Order.Status.DRAFT);
        assertThat(first.expiresAt()).isNull();
        assertThat(first.totalAmount() - first.discountAmount()).isEqualTo(1900);
        assertThat(reserved()).isZero();
        verify(couponRedemptionService, never()).reserve(any(UUID.class), anyList(), any());
    }

    @Test
    @DisplayName("결제하기를 누르면 10분 동안 예약하고 다시 눌러도 예약·주문번호·기한을 유지한다")
    void reservesOnceForTenMinutes() {
        OrderView order = pendingOrder();
        assertThat(order.status()).isEqualTo(Order.Status.PENDING);
        OrderPayment retried =
                orderPaymentService.startPayment(memberId, order.orderNumber(), 4900);
        assertThat(retried.expiresAt()).isEqualTo(order.expiresAt());
        assertThat(retried.sellerAmounts()).containsExactly(new SellerAmount(SELLER_ID, 4900));
        assertThat(reserved()).isEqualTo(2);
        verify(couponRedemptionService).reserve(eq(memberId), anyList(), any());
        assertThat(
                        jdbc.queryForObject(
                                "select expires_at = updated_at + interval '10 minutes' from orders where id=?",
                                Boolean.class,
                                order.id()))
                .isTrue();
    }

    @Test
    @DisplayName("마지막 재고를 두 주문이 동시에 결제하면 하나만 예약한다")
    void reservesLastStockForOneOrder() throws Exception {
        OrderView first =
                orderService.createOrder(
                        new CreateOrderCommand(memberId, "a", false, List.of(item(skuId, 10))));
        OrderView second =
                orderService.createOrder(
                        new CreateOrderCommand(memberId, "b", false, List.of(item(skuId, 10))));
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<Boolean>> results =
                    List.of(first, second).stream()
                            .map(
                                    order ->
                                            pool.submit(
                                                    () -> {
                                                        start.await();
                                                        try {
                                                            orderPaymentService.startPayment(
                                                                    memberId,
                                                                    order.orderNumber(),
                                                                    12900);
                                                            return true;
                                                        } catch (
                                                                InsufficientSkuStockException
                                                                        failure) {
                                                            return false;
                                                        }
                                                    }))
                            .toList();
            start.countDown();
            assertThat(results.get(0).get(10, TimeUnit.SECONDS))
                    .isNotEqualTo(results.get(1).get(10, TimeUnit.SECONDS));
        }
        assertThat(reserved()).isEqualTo(10);
        assertThat(countOrders("PENDING")).isEqualTo(1);
        assertThat(countOrders("DRAFT")).isEqualTo(1);
    }

    @Test
    @DisplayName("두 번째 SKU의 재고가 부족하면 앞 품목의 예약도 롤백하고 주문서를 유지한다")
    void rollsBackWhenLaterSkuIsOutOfStock() {
        skuService.registerSku(skuId + 1, 8, SELLER_ID, 1000, 1);
        OrderView draft =
                orderService.createOrder(
                        new CreateOrderCommand(
                                memberId,
                                "same",
                                false,
                                List.of(
                                        new CreateOrderCommand.Item(skuId + 1, 7, 2, null),
                                        new CreateOrderCommand.Item(skuId, 7, 2, null))));
        assertThatThrownBy(
                        () -> orderPaymentService.startPayment(memberId, draft.orderNumber(), 4000))
                .isInstanceOf(InsufficientSkuStockException.class);
        assertThat(reserved()).isZero();
        assertThat(findOrder(draft.orderNumber())).isEqualTo(draft);
    }

    @Test
    @DisplayName("주문서를 보는 동안 가격이 바뀌면 예약 없이 금액만 갱신하고 확인한 금액으로 다시 결제한다")
    void refreshesAmountWhenPriceChanged() {
        OrderView draft = orderService.createOrder(command(2));
        skuService.changePrice(skuId, SELLER_ID, 1200);
        assertThatThrownBy(() -> orderCheckoutService.checkout(memberId, draft.orderNumber(), 4900))
                .isInstanceOfSatisfying(
                        OrderAmountChangedException.class,
                        changed -> assertThat(changed.getCurrentAmount()).isEqualTo(5300));
        OrderView refreshed = findOrder(draft.orderNumber());
        assertThat(refreshed.status()).isEqualTo(Order.Status.DRAFT);
        assertThat(refreshed.items().getFirst().unitPrice()).isEqualTo(1200);
        assertThat(reserved()).isZero();
        verifyNoInteractions(paymentClient);

        PaymentWindow window = new PaymentWindow(draft.orderNumber() + "-1", "TOSS", 5300);
        when(paymentClient.openPaymentWindow(any())).thenReturn(window);
        assertThat(
                        orderCheckoutService
                                .checkout(memberId, draft.orderNumber(), 5300)
                                .paymentWindow())
                .isEqualTo(window);
        assertThat(reserved()).isEqualTo(2);
    }

    @Test
    @DisplayName("쿠폰 할인으로 결제 금액이 0원이면 주문서를 만들지 않는다")
    void rejectsZeroPaymentAmount() {
        stubCouponDiscount(2000);
        assertThatThrownBy(() -> orderService.createOrder(command(2)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("결제 금액은 1원 이상이어야 합니다.");
        assertThat(orderRepository.findByMemberIdAndRequestKey(memberId, "same")).isEmpty();
    }

    @Test
    @DisplayName("결제 대기 주문을 수정하면 예약을 풀고 새 주문번호를 발급해 이전 번호로는 승인할 수 없다")
    void issuesNewOrderNumberWhenPendingOrderChanges() {
        OrderView order = pendingOrder();
        OrderView changed =
                orderService.changeItems(memberId, order.orderNumber(), List.of(item(skuId, 3)));
        assertThat(changed.id()).isEqualTo(order.id());
        assertThat(changed.orderNumber()).isNotEqualTo(order.orderNumber());
        assertThat(changed.status()).isEqualTo(Order.Status.DRAFT);
        assertThat(changed.expiresAt()).isNull();
        assertThat(changed.totalAmount() - changed.discountAmount()).isEqualTo(2900);
        assertThat(reserved()).isZero();
        verify(couponRedemptionService).release(memberId, List.of(memberCouponId));
        assertThatThrownBy(
                        () ->
                                orderCheckoutService.approve(
                                        memberId, order.orderNumber(), "key", "window"))
                .isInstanceOf(OrderNotFoundException.class);
        verifyNoInteractions(paymentClient);

        OrderView changedAgain =
                orderService.changeItems(memberId, changed.orderNumber(), List.of(item(skuId, 1)));
        assertThat(changedAgain.orderNumber()).isEqualTo(changed.orderNumber());
        assertThat(findOrder(changed.orderNumber()).items()).hasSize(1);
        assertThatThrownBy(
                        () ->
                                orderService.changeItems(
                                        UUID.randomUUID(),
                                        changed.orderNumber(),
                                        List.of(item(skuId, 1))))
                .isInstanceOf(OrderNotFoundException.class);
    }

    @Test
    @DisplayName("주문 수정이 중간에 실패하면 이전 주문번호와 예약을 그대로 유지한다")
    void keepsPendingOrderWhenChangeFails() {
        OrderView order = pendingOrder();
        assertThatThrownBy(
                        () ->
                                orderService.changeItems(
                                        memberId,
                                        order.orderNumber(),
                                        List.of(new CreateOrderCommand.Item(skuId, 7, 0, null))))
                .isInstanceOf(IllegalArgumentException.class);
        stubCouponDiscount(1000);
        assertThatThrownBy(
                        () ->
                                orderService.changeItems(
                                        memberId, order.orderNumber(), List.of(item(skuId, 1))))
                .hasMessage("결제 금액은 1원 이상이어야 합니다.");
        assertThat(findOrder(order.orderNumber())).isEqualTo(order);
        assertThat(reserved()).isEqualTo(2);
    }

    @Test
    @DisplayName("주문 수정과 승인 시작이 겹치면 하나만 반영한다")
    void appliesOnlyOneOfChangeAndApproval() throws Exception {
        OrderView order = pendingOrder();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Boolean> change =
                    pool.submit(
                            () -> {
                                start.await();
                                try {
                                    orderService.changeItems(
                                            memberId, order.orderNumber(), List.of(item(skuId, 1)));
                                    return true;
                                } catch (IllegalStateException failure) {
                                    return false;
                                }
                            });
            Future<Boolean> approval =
                    pool.submit(
                            () -> {
                                start.await();
                                try {
                                    return startApproval(order).started();
                                } catch (OrderNotFoundException failure) {
                                    return false;
                                }
                            });
            start.countDown();
            boolean changed = change.get(10, TimeUnit.SECONDS);
            assertThat(approval.get(10, TimeUnit.SECONDS)).isNotEqualTo(changed);
            assertThat(reserved()).isEqualTo(changed ? 0 : 2);
        }
    }

    @Test
    @DisplayName("없는 상품 버전 및 Catalog 조회 실패는 주문을 남기지 않는다")
    void leavesNothingWhenProductVersionCheckFails() {
        when(catalogClient.findProducts(List.of(new ProductVersion(skuId, 8, 7))))
                .thenReturn(Map.of())
                .thenThrow(new CatalogRequestFailedException("HTTP 503"));
        assertThatThrownBy(() -> orderService.createOrder(command(2)))
                .isInstanceOf(ProductVersionNotFoundException.class);
        assertThatThrownBy(() -> orderService.createOrder(command(2)))
                .isInstanceOf(CatalogRequestFailedException.class);
        assertThat(orderRepository.findByMemberIdAndRequestKey(memberId, "same")).isEmpty();
    }

    private void hideProduct() {
        ProductVersion version = new ProductVersion(skuId, 8, 7);
        when(catalogClient.findProducts(anyList()))
                .thenReturn(Map.of(version, product(version, false)));
    }

    @Test
    @DisplayName("주문할 수 없게 된 상품은 새 주문과 품목 변경을 거절하고 기존 주문과 재고 예약은 그대로 둔다")
    void rejectsNotOrderableProduct() {
        OrderView pending = pendingOrder();
        hideProduct();
        CreateOrderCommand newOrder =
                new CreateOrderCommand(memberId, "after-hide", false, List.of(item(skuId, 1)));
        assertThatThrownBy(() -> orderService.createOrder(newOrder))
                .isInstanceOf(ProductNotOrderableException.class);
        assertThatThrownBy(
                        () ->
                                orderService.changeItems(
                                        memberId, pending.orderNumber(), List.of(item(skuId, 1))))
                .isInstanceOf(ProductNotOrderableException.class);
        assertThat(orderRepository.findByMemberIdAndRequestKey(memberId, "after-hide")).isEmpty();
        assertThat(findOrder(pending.orderNumber()).status()).isEqualTo(Order.Status.PENDING);
        assertThat(reserved()).isEqualTo(2);
    }

    @Test
    @DisplayName("상품을 숨기기 전에 만든 주문서는 다시 받을 수 있고 결제도 시작할 수 있다")
    void paysOrderCreatedBeforeHiding() {
        OrderView draft = orderService.createOrder(command(2));
        hideProduct();
        assertThat(orderService.createOrder(command(2)).orderNumber())
                .isEqualTo(draft.orderNumber());
        orderPaymentService.startPayment(memberId, draft.orderNumber(), 4900);
        assertThat(findOrder(draft.orderNumber()).status()).isEqualTo(Order.Status.PENDING);
        assertThat(findProduct(draft)).isNotNull();
    }

    @Test
    @DisplayName("Catalog에 장애가 나도 이미 만든 주문은 같은 요청 키로 다시 받을 수 있다")
    void returnsExistingOrderWithoutCatalog() {
        OrderView draft = orderService.createOrder(command(2));
        reset(catalogClient);
        when(catalogClient.findProducts(anyList()))
                .thenThrow(new CatalogRequestFailedException("HTTP 503"));
        assertThat(orderService.createOrder(command(2)).orderNumber())
                .isEqualTo(draft.orderNumber());
        verifyNoInteractions(catalogClient);
    }

    @Test
    @DisplayName("바꿀 상품의 버전을 확인하지 못하면 결제 대기 주문과 재고 예약을 그대로 둔다")
    void keepsPendingOrderWhenCatalogFailsOnChange() {
        OrderView pending = pendingOrder();
        when(catalogClient.findProducts(anyList()))
                .thenThrow(new CatalogRequestFailedException("HTTP 503"));
        assertThatThrownBy(
                        () ->
                                orderService.changeItems(
                                        memberId, pending.orderNumber(), List.of(item(skuId, 1))))
                .isInstanceOf(CatalogRequestFailedException.class);
        assertThat(findOrder(pending.orderNumber()).status()).isEqualTo(Order.Status.PENDING);
        assertThat(reserved()).isEqualTo(2);
    }

    @Test
    @DisplayName("Catalog를 기다리는 동안 같은 요청이 먼저 주문을 만들었으면 그 주문을 반환한다")
    void returnsOrderCreatedWhileWaitingForCatalog() {
        List<OrderView> createdFirst = new ArrayList<>();
        ProductVersion requested = new ProductVersion(skuId, 8, 7);
        Map<ProductVersion, ProductDisplay> products = Map.of(requested, product(requested));
        when(catalogClient.findProducts(anyList()))
                .thenAnswer(
                        invocation -> {
                            // DB 트랜잭션을 연 채 Catalog를 기다리지 않는다.
                            assertThat(
                                            TransactionSynchronizationManager
                                                    .isActualTransactionActive())
                                    .isFalse();
                            createdFirst.add(orderService.createOrder(command(2)));
                            return products;
                        })
                .thenReturn(products);
        OrderView order = orderService.createOrder(command(2));
        assertThat(createdFirst).hasSize(1);
        assertThat(order.id()).isEqualTo(createdFirst.getFirst().id());
    }

    @Test
    @DisplayName("주문 조회는 주문 당시 버전의 상품 정보를 합치고, Catalog에 장애가 나면 주문만 반환한다")
    void combinesOrderWithProductDisplay() {
        OrderView order = orderService.createOrder(command(2));
        OrderDetail detail = orderDetailService.getOrderDetail(memberId, order.orderNumber());
        assertThat(detail.order()).isEqualTo(findOrder(order.orderNumber()));
        assertThat(detail.items().getFirst().product().name()).isEqualTo("반팔 티셔츠");
        verify(catalogClient, times(2)).findProducts(List.of(new ProductVersion(skuId, 8, 7)));

        when(catalogClient.findProducts(anyList()))
                .thenThrow(new CatalogRequestFailedException("HTTP 503"));
        OrderDetail withoutProducts =
                orderDetailService.getOrderDetail(memberId, order.orderNumber());
        assertThat(withoutProducts.order()).isEqualTo(detail.order());
        assertThat(withoutProducts.items().getFirst().product()).isNull();
        assertThat(withoutProducts.items().getFirst().productId()).isEqualTo(8);
    }

    @Test
    @DisplayName("장바구니에 없거나 수량이 달라진 SKU는 주문과 재고 예약을 만들지 않는다")
    void rejectsMissingOrChangedCartSku() {
        CreateOrderCommand.Item requestedItem = new CreateOrderCommand.Item(skuId, 7, 2, null);
        CreateOrderCommand command =
                new CreateOrderCommand(memberId, "cart", true, List.of(requestedItem));
        when(cartService.listItems(memberId)).thenReturn(List.of(new CartItemView(skuId + 1, 2)));
        assertThatThrownBy(() -> orderService.createOrder(command))
                .isInstanceOf(CartItemNotFoundException.class);

        when(cartService.listItems(memberId)).thenReturn(List.of(new CartItemView(skuId, 3)));
        assertThatThrownBy(() -> orderService.createOrder(command))
                .isInstanceOf(CartQuantityChangedException.class);
        assertThat(skuService.getSellerSku(skuId, SELLER_ID).reserved()).isZero();
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from orders where member_id = ?",
                                Long.class,
                                memberId.toString()))
                .isZero();
    }

    @Test
    @DisplayName("바로 구매, 장바구니 주문, 주문 수정 모두 SKU가 101종류면 조회와 예약 전에 거절한다")
    void rejectsMoreThanOneHundredSkus() {
        List<CreateOrderCommand.Item> requestedItems =
                LongStream.rangeClosed(1, 101)
                        .mapToObj(id -> new CreateOrderCommand.Item(id, 7, 1, null))
                        .toList();
        for (boolean cartOrder : new boolean[] {false, true}) {
            CreateOrderCommand command =
                    new CreateOrderCommand(memberId, "many", cartOrder, requestedItems);
            assertThatThrownBy(() -> orderService.createOrder(command))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("한 번에 최대 100종류까지 주문할 수 있습니다.");
        }
        verifyNoInteractions(cartService, catalogClient);
        OrderView draft = orderService.createOrder(command(2));
        assertThatThrownBy(
                        () ->
                                orderService.changeItems(
                                        memberId, draft.orderNumber(), requestedItems))
                .hasMessage("한 번에 최대 100종류까지 주문할 수 있습니다.");
        assertThat(skuService.getSellerSku(skuId, SELLER_ID).reserved()).isZero();
    }

    @Test
    @DisplayName("장바구니 주문의 중복 승인으로 재고·쿠폰·장바구니를 두 번 변경하지 않는다")
    void completesCartPurchaseOnceForDuplicateApproval() {
        when(cartService.listItems(memberId))
                .thenReturn(List.of(new CartItemView(skuId, 2), new CartItemView(skuId + 1, 1)));
        OrderView draft =
                orderService.createOrder(
                        new CreateOrderCommand(memberId, "cart", true, List.of(item(skuId, 2))));
        orderPaymentService.startPayment(memberId, draft.orderNumber(), 4900);
        verify(cartService, never()).removeItems(any(), anyList());
        assertThat(startApproval(draft).started()).isTrue();
        assertThat(startApproval(draft).started()).isFalse();
        assertThat(orderPaymentService.confirmApproval(draft.id())).isEqualTo(Order.Status.PAID);
        orderPaymentService.confirmApproval(draft.id());
        verify(cartService).removeItems(memberId, List.of(skuId));
        verify(couponRedemptionService).confirmUse(memberId, List.of(memberCouponId));
        assertThat(reserved()).isZero();
        assertThat(available()).isEqualTo(8);
        assertThat(compensations(draft.orderNumber())).isEmpty();
    }

    @Test
    @DisplayName("승인이 거절되면 예약을 유지한 채 같은 주문번호로 다시 결제하고 늦은 거절은 새 시도를 바꾸지 않는다")
    void retriesAfterDeclineWithSameReservation() {
        OrderView order = pendingOrder();
        when(paymentClient.approve(memberId, order.orderNumber(), "key-1", "window-1", 4900))
                .thenReturn(new ApprovalResult(ApprovalResult.Outcome.DECLINED, "한도 초과"));
        assertThat(
                        orderCheckoutService
                                .approve(memberId, order.orderNumber(), "key-1", "window-1")
                                .declineMessage())
                .isEqualTo("한도 초과");
        OrderView declined = findOrder(order.orderNumber());
        assertThat(declined.status()).isEqualTo(Order.Status.PENDING);
        assertThat(declined.expiresAt()).isEqualTo(order.expiresAt());
        assertThat(declined.processingExpiresAt()).isNull();
        assertThat(reserved()).isEqualTo(2);

        ApprovalStart retry = startApproval(order);
        Instant previousDeadline = retry.resultDeadline().minusSeconds(30);
        assertThat(orderPaymentService.declineApproval(order.id(), previousDeadline, null))
                .isEqualTo(Order.Status.PROCESSING);
        assertThat(orderPaymentService.declineApproval(order.id(), retry.resultDeadline(), null))
                .isEqualTo(Order.Status.PENDING);
    }

    @Test
    @DisplayName("[ORD-EVENT-01] 결제 기한이 지난 뒤 거절을 확인하면 환불 요청 없이 예약을 풀고 거절 이벤트 하나로 만료한다")
    void expiresWithoutCompensationWhenDeclinedLate() throws Exception {
        OrderView order = pendingOrder();
        ApprovalStart approval = startApproval(order);
        jdbc.update("update orders set expires_at=clock_timestamp() where id=?", order.id());
        assertThat(orderPaymentService.declineApproval(order.id(), approval.resultDeadline(), null))
                .isEqualTo(Order.Status.EXPIRED);
        assertThat(reserved()).isZero();
        verify(couponRedemptionService).release(memberId, List.of(memberCouponId));
        assertThat(compensations(order.orderNumber())).isEmpty();
        // 만료 이벤트까지 남기면 Notification이 실패 알림과 만료 알림을 모두 보낸다.
        List<JsonNode> events = orderEvents(order.id());
        assertThat(events)
                .extracting(event -> event.get("eventType").asText())
                .containsExactly("OrderPaymentStarted", "OrderPaymentDeclined");
        assertThat(events.getLast().at("/payload/retryable").asBoolean(true)).isFalse();
    }

    @Test
    @DisplayName("승인 결과를 5분 안에 모르면 예약을 풀고 전액 환불을 한 번 요청하며 늦은 성공은 반영하지 않는다")
    void requestsCompensationOnceWhenResultStaysUnknown() throws Exception {
        OrderView order = pendingOrder();
        when(paymentClient.approve(any(), any(), any(), any(), anyLong()))
                .thenReturn(new ApprovalResult(ApprovalResult.Outcome.UNKNOWN, null));
        assertThat(
                        orderCheckoutService
                                .approve(memberId, order.orderNumber(), "key", "window")
                                .status())
                .isEqualTo(Order.Status.PROCESSING);
        assertThat(
                        jdbc.queryForObject(
                                "select processing_expires_at = updated_at + interval '5 minutes' from orders where id=?",
                                Boolean.class,
                                order.id()))
                .isTrue();
        jdbc.update(
                "update orders set processing_expires_at=clock_timestamp() where id=?", order.id());
        runTwice(() -> orderPaymentService.processDeadline(order.id()));
        assertThat(orderPaymentService.confirmApproval(order.id())).isEqualTo(Order.Status.EXPIRED);

        verify(couponRedemptionService, never()).confirmUse(any(UUID.class), anyList());
        verify(couponRedemptionService).release(memberId, List.of(memberCouponId));
        assertThat(available()).isEqualTo(10);
        List<String> requests = compensations(order.orderNumber());
        assertThat(requests).hasSize(1);
        JsonNode event = objectMapper.readTree(requests.getFirst());
        JsonNode request = event.path("payload");
        assertThat(event.path("eventType").asText()).isEqualTo("RefundRequested");
        assertThat(event.path("aggregateId").asText()).isEqualTo(order.orderNumber());
        assertThat(request.path("refundRequestId").asText())
                .isEqualTo("comp-" + order.orderNumber());
        assertThat(request.path("purpose").asText()).isEqualTo("SYSTEM_COMPENSATION");
        assertThat(request.path("reason").asText()).isEqualTo("APPROVAL_UNKNOWN");
        assertThat(request.path("amount").asLong()).isEqualTo(4900);
        assertThat(request.path("items").toString())
                .isEqualTo("[{\"sellerId\":\"" + SELLER_ID + "\",\"amount\":4900}]");
        assertThat(request.has("paymentId")).isFalse();
        assertThat(Instant.parse(request.path("requestedAt").asText())).isNotNull();
    }

    @Test
    @DisplayName("만료 중 예약 해제나 환불 요청 저장이 실패하면 주문·예약·요청을 모두 이전 상태로 남긴다")
    void rollsBackExpirationWhenCompensationFails() {
        OrderView order = pendingOrder();
        startApproval(order);
        jdbc.update(
                "update orders set processing_expires_at=clock_timestamp() where id=?", order.id());
        jdbc.execute("alter table event_outbox add constraint reject_all check (false) not valid");
        try {
            assertThatThrownBy(() -> orderPaymentService.processDeadline(order.id()))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("alter table event_outbox drop constraint reject_all");
        }
        assertThat(findOrder(order.orderNumber()).status()).isEqualTo(Order.Status.PROCESSING);
        assertThat(reserved()).isEqualTo(2);
        orderPaymentService.processDeadline(order.id());
        assertThat(findOrder(order.orderNumber()).status()).isEqualTo(Order.Status.EXPIRED);
        assertThat(compensations(order.orderNumber())).hasSize(1);
    }

    @Test
    @DisplayName("승인 성공과 만료가 겹치면 구매 확정과 환불 요청 중 하나만 남긴다")
    void appliesOnlyOneOfApprovalAndExpiration() throws Exception {
        OrderView order = pendingOrder();
        startApproval(order);
        jdbc.update(
                "update orders set processing_expires_at=clock_timestamp() + interval '50 milliseconds' where id=?",
                order.id());
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> expiration =
                    pool.submit(
                            () -> {
                                while (findOrder(order.orderNumber()).status()
                                        == Order.Status.PROCESSING) {
                                    orderPaymentService.processDeadline(order.id());
                                }
                            });
            Future<Order.Status> approval =
                    pool.submit(
                            () -> {
                                Thread.sleep(50);
                                return orderPaymentService.confirmApproval(order.id());
                            });
            expiration.get(10, TimeUnit.SECONDS);
            boolean paid = approval.get(10, TimeUnit.SECONDS) == Order.Status.PAID;
            assertThat(compensations(order.orderNumber())).hasSize(paid ? 0 : 1);
            assertThat(reserved()).isZero();
            assertThat(available()).isEqualTo(paid ? 8 : 10);
        }
    }

    @Test
    @DisplayName("승인 응답을 놓치거나 서버가 재시작해도 조회로 결과를 이어서 반영하고 승인은 다시 요청하지 않는다")
    void appliesResultFoundByPolling() {
        OrderView order = pendingOrder();
        startApproval(order);
        when(paymentClient.findApprovalResult(order.orderNumber()))
                .thenThrow(new ResourceAccessException("응답 없음"))
                .thenReturn(new ApprovalResult(ApprovalResult.Outcome.UNKNOWN, null))
                .thenReturn(new ApprovalResult(ApprovalResult.Outcome.APPROVED, null));
        pollApprovalResults();
        pollApprovalResults();
        assertThat(findOrder(order.orderNumber()).status()).isEqualTo(Order.Status.PROCESSING);
        pollApprovalResults();
        assertThat(findOrder(order.orderNumber()).status()).isEqualTo(Order.Status.PAID);
        pollApprovalResults();
        verify(paymentClient, times(3)).findApprovalResult(order.orderNumber());
        verify(paymentClient, never()).approve(any(), any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("한 주문의 결과 반영이 실패해도 다음 주문의 결과를 반영한다")
    void isolatesFailedApprovalResult() {
        OrderView failing = pendingOrder();
        startApproval(failing);
        OrderView next =
                orderService.createOrder(
                        new CreateOrderCommand(
                                memberId,
                                "next",
                                false,
                                List.of(new CreateOrderCommand.Item(skuId, 7, 1, null))));
        orderPaymentService.startPayment(memberId, next.orderNumber(), 4000);
        startApproval(next);
        when(paymentClient.findApprovalResult(any()))
                .thenReturn(new ApprovalResult(ApprovalResult.Outcome.APPROVED, null));
        doThrow(new IllegalStateException("쿠폰 사용 실패"))
                .when(couponRedemptionService)
                .confirmUse(memberId, List.of(memberCouponId));
        pollApprovalResults();
        assertThat(findOrder(failing.orderNumber()).status()).isEqualTo(Order.Status.PROCESSING);
        assertThat(findOrder(next.orderNumber()).status()).isEqualTo(Order.Status.PAID);
        jdbc.update("delete from orders where id=?", failing.id());
    }

    @Test
    @DisplayName("결제 기한이 지난 주문은 정리 전이어도 승인을 요청하지 않고 예약을 한 번만 해제한다")
    void expiresPendingOrderWithoutCompensation() throws Exception {
        OrderView order = pendingOrder();
        orderPaymentService.processDeadline(order.id());
        assertThat(findOrder(order.orderNumber()).status()).isEqualTo(Order.Status.PENDING);
        jdbc.update("update orders set expires_at=clock_timestamp() where id=?", order.id());
        assertThat(
                        orderCheckoutService
                                .approve(memberId, order.orderNumber(), "key", "window")
                                .status())
                .isEqualTo(Order.Status.EXPIRED);
        runTwice(() -> orderPaymentService.processDeadline(order.id()));
        assertThat(
                        orderCheckoutService
                                .checkout(memberId, order.orderNumber(), 4900)
                                .paymentWindow())
                .isNull();
        verifyNoInteractions(paymentClient);
        verify(couponRedemptionService).release(memberId, List.of(memberCouponId));
        assertThat(available()).isEqualTo(10);
        assertThat(compensations(order.orderNumber())).isEmpty();
    }

    @Test
    @DisplayName("품목 성공 누계로 부분·전량 환불을 조회하고 헤더 결제 상태와 당시 할인을 보존한다")
    void showsRefundProgressFromItemTotals() {
        OrderView order = pendingOrder();
        long itemId = order.items().getFirst().id();
        startApproval(order);
        orderPaymentService.confirmApproval(order.id());
        transactions.executeWithoutResult(
                tx -> {
                    List<OrderRefundService.Item> lockedItems =
                            orderRefundService.lockItems(
                                    memberId, order.orderNumber(), List.of(itemId));
                    assertThat(lockedItems.getFirst().memberCouponId()).isEqualTo(memberCouponId);
                    orderRefundService.recordRefund(itemId, 1);
                });
        assertThat(orderQueryService.getOrder(memberId, order.orderNumber()).refundStatus())
                .isEqualTo(OrderRefundStatus.PARTIALLY_REFUNDED);
        transactions.executeWithoutResult(tx -> orderRefundService.recordRefund(itemId, 2));
        OrderView completed = orderQueryService.getOrder(memberId, order.orderNumber());
        assertThat(completed.refundStatus()).isEqualTo(OrderRefundStatus.REFUNDED);
        assertThat(completed.status()).isEqualTo(Order.Status.PAID);
        assertThat(completed.items().getFirst().discountAmount()).isEqualTo(100);
        assertThat(
                        jdbc.queryForObject(
                                "select member_coupon_id from order_item where id=?",
                                String.class,
                                itemId))
                .isNull();
        assertThatThrownBy(() -> orderQueryService.getOrder(UUID.randomUUID(), order.orderNumber()))
                .isInstanceOf(OrderNotFoundException.class);
    }

    @Test
    @DisplayName("앞 주문의 처리가 실패해도 200건을 넘는 만료 주문을 한 번의 실행에서 모두 처리한다")
    void expiresEveryDueOrderInOneRun() {
        long failingId = pendingOrder().id();
        jdbc.update("update orders set expires_at=clock_timestamp() where id=?", failingId);
        doThrow(new IllegalStateException("쿠폰 해제 실패"))
                .when(couponRedemptionService)
                .release(memberId, List.of(memberCouponId));
        jdbc.update(
                """
                insert into orders (order_number, member_id, request_key, is_cart_order, status,
                                    total_amount, discount_amount, expires_at, created_at, updated_at)
                select 'due-' || ? || n, ?, 'due-' || n, false, 'PENDING', 0, 0,
                       clock_timestamp(), clock_timestamp(), clock_timestamp()
                from generate_series(1, 401) n
                """,
                memberId.toString().substring(0, 8),
                memberId.toString());

        new OrderDeadlineScheduler(orderRepository, orderPaymentService).processDueOrders();

        assertThat(countOrders("EXPIRED")).isEqualTo(401);
        assertThat(countOrders("PENDING")).isEqualTo(1);
        assertThat(skuService.getSellerSku(skuId, SELLER_ID).reserved()).isEqualTo(2);
        jdbc.update("delete from orders where id=?", failingId);
    }

    @Test
    @DisplayName("환불 품목을 잠가도 주문 행은 잠그지 않고 같은 품목의 동시 환불만 기다리게 한다")
    void locksOnlyOrderItemsForRefund() {
        OrderView order = pendingOrder();
        long itemId = order.items().getFirst().id();
        startApproval(order);
        orderPaymentService.confirmApproval(order.id());
        transactions.executeWithoutResult(
                tx -> {
                    assertThat(
                                    orderRefundService.lockItems(
                                            memberId, order.orderNumber(), List.of(itemId)))
                            .hasSize(1);
                    assertThat(lockableFromAnotherConnection("orders", order.id())).isTrue();
                    assertThat(lockableFromAnotherConnection("order_item", itemId)).isFalse();
                });
    }

    @Test
    @DisplayName("결제창에는 같은 판매자의 품목을 합산하고 판매자마다 배송비를 더해 보낸다")
    void sumsPaymentAmountsBySeller() {
        UUID secondSeller = UUID.fromString("3f2a1c00-0000-4000-8000-000000000002");
        UUID freeSeller = UUID.fromString("3f2a1c00-0000-4000-8000-000000000003");
        skuService.registerSku(skuId + 1, 8, SELLER_ID, 500, 10);
        skuService.registerSku(skuId + 2, 8, secondSeller, 700, 10);
        skuService.registerSku(skuId + 3, 8, freeSeller, 1000, 10);
        stubCouponDiscount(1000);
        OrderView draft =
                orderService.createOrder(
                        new CreateOrderCommand(
                                memberId,
                                "sellers",
                                false,
                                List.of(
                                        new CreateOrderCommand.Item(skuId, 7, 2, null),
                                        new CreateOrderCommand.Item(skuId + 1, 7, 1, null),
                                        new CreateOrderCommand.Item(skuId + 2, 7, 3, null),
                                        item(skuId + 3, 1))));
        OrderPayment payment =
                orderPaymentService.startPayment(memberId, draft.orderNumber(), 13600);
        assertThat(payment.amount()).isEqualTo(13600);
        assertThat(payment.sellerAmounts())
                .containsExactly(
                        new SellerAmount(SELLER_ID, 5500),
                        new SellerAmount(secondSeller, 5100),
                        new SellerAmount(freeSeller, 3000));
    }

    @Test
    @DisplayName("다른 탭에서 이미 결제하기를 누른 주문을 옛 금액으로 결제하면 예약은 유지하고 현재 금액을 안내한다")
    void reportsCurrentAmountOfPendingOrder() {
        OrderView order = pendingOrder();
        assertThatThrownBy(() -> orderCheckoutService.checkout(memberId, order.orderNumber(), 4800))
                .isInstanceOfSatisfying(
                        OrderAmountChangedException.class,
                        changed -> assertThat(changed.getCurrentAmount()).isEqualTo(4900));
        assertThat(findOrder(order.orderNumber())).isEqualTo(order);
        assertThat(reserved()).isEqualTo(2);
        verifyNoInteractions(paymentClient);
    }

    @Test
    @DisplayName("결제 기한이 지난 주문은 정리 전이든 후든 수정할 수 없다")
    void rejectsChangingOverdueOrder() {
        OrderView order = pendingOrder();
        jdbc.update("update orders set expires_at=clock_timestamp() where id=?", order.id());
        assertThatThrownBy(() -> changeQuantity(order)).isInstanceOf(IllegalStateException.class);
        assertThat(reserved()).isEqualTo(2);
        orderPaymentService.processDeadline(order.id());
        assertThatThrownBy(() -> changeQuantity(order)).isInstanceOf(IllegalStateException.class);
        assertThat(findOrder(order.orderNumber()).status()).isEqualTo(Order.Status.EXPIRED);
        assertThat(reserved()).isZero();
    }

    private void changeQuantity(OrderView order) {
        orderService.changeItems(memberId, order.orderNumber(), List.of(item(skuId, 1)));
    }

    @Test
    @DisplayName("승인을 동시에 두 번 눌러도 Payment에는 한 번만 요청한다")
    void requestsApprovalOnceForConcurrentClicks() throws Exception {
        OrderView order = pendingOrder();
        when(paymentClient.approve(any(), any(), any(), any(), anyLong()))
                .thenReturn(new ApprovalResult(ApprovalResult.Outcome.APPROVED, null));
        runTwice(
                () -> orderCheckoutService.approve(memberId, order.orderNumber(), "key", "window"));
        verify(paymentClient, times(1)).approve(any(), any(), any(), any(), anyLong());
        assertThat(findOrder(order.orderNumber()).status()).isEqualTo(Order.Status.PAID);
        assertThat(available()).isEqualTo(8);
    }

    @Test
    @DisplayName("거절 응답보다 조회 결과가 먼저 결제를 확정했으면 거절 사유를 보여 주지 않는다")
    void hidesLateDeclineMessageForPaidOrder() {
        OrderView order = pendingOrder();
        when(paymentClient.approve(any(), any(), any(), any(), anyLong()))
                .thenAnswer(
                        invocation -> {
                            orderPaymentService.confirmApproval(order.id());
                            return new ApprovalResult(ApprovalResult.Outcome.DECLINED, "한도 초과");
                        });
        assertThat(orderCheckoutService.approve(memberId, order.orderNumber(), "key", "window"))
                .isEqualTo(new OrderApproval(Order.Status.PAID, null));
    }

    @Test
    @DisplayName("결과를 기다리는 주문이 한 번의 조회량보다 많으면 다음 실행에서 이어서 모두 확인한다")
    void checksEveryApprovalAcrossRuns() {
        jdbc.update(
                """
                insert into orders (order_number, member_id, request_key, is_cart_order, status,
                                    total_amount, discount_amount, expires_at, processing_expires_at,
                                    created_at, updated_at)
                select 'wait-' || ? || n, ?, 'wait-' || n, false, 'PROCESSING', 1000, 0, now(),
                       now() + interval '5 minutes', now(), now()
                from generate_series(1, 250) n
                """,
                memberId.toString().substring(0, 8),
                memberId.toString());
        try {
            List<String> orderNumbers =
                    jdbc.queryForList(
                            "select order_number from orders where member_id=?",
                            String.class,
                            memberId.toString());
            when(paymentClient.findApprovalResult(any()))
                    .thenReturn(new ApprovalResult(ApprovalResult.Outcome.UNKNOWN, null));
            long waiting =
                    jdbc.queryForObject(
                            "select count(*) from orders where status='PROCESSING' and processing_expires_at > now()",
                            Long.class);
            OrderApprovalResultScheduler scheduler =
                    new OrderApprovalResultScheduler(
                            orderRepository, paymentClient, orderCheckoutService);
            for (long checked = 0; checked < waiting; checked += 100) {
                scheduler.checkApprovalResults();
            }
            orderNumbers.forEach(
                    orderNumber -> verify(paymentClient).findApprovalResult(orderNumber));
        } finally {
            jdbc.update("delete from orders where member_id=?", memberId.toString());
        }
    }

    private void pollApprovalResults() {
        new OrderApprovalResultScheduler(orderRepository, paymentClient, orderCheckoutService)
                .checkApprovalResults();
    }

    private void runTwice(Runnable action) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> firstRun = pool.submit(action);
            Future<?> secondRun = pool.submit(action);
            firstRun.get(10, TimeUnit.SECONDS);
            secondRun.get(10, TimeUnit.SECONDS);
        }
    }

    private List<String> compensations(String orderNumber) {
        return jdbc.queryForList(
                "select payload from event_outbox where topic='commerce.refund.requests.v1' and message_key=?",
                String.class,
                orderNumber);
    }

    /** 주문 이벤트 봉투를 저장 순서대로 돌려준다. */
    private List<JsonNode> orderEvents(long orderId) throws Exception {
        List<JsonNode> events = new ArrayList<>();
        for (String payload :
                jdbc.queryForList(
                        "select payload from event_outbox where topic='commerce.orders.v1' and message_key=? order by id",
                        String.class,
                        "order:" + orderId)) {
            events.add(objectMapper.readTree(payload));
        }
        return events;
    }

    private long countOrders(String status) {
        return jdbc.queryForObject(
                "select count(*) from orders where member_id=? and status=?",
                Long.class,
                memberId.toString(),
                status);
    }

    private boolean lockableFromAnotherConnection(String table, long id) {
        try (Connection connection = DriverManager.getConnection(URL, USER, PASSWORD);
                Statement statement = connection.createStatement()) {
            return statement
                    .executeQuery(
                            "select id from %s.%s where id=%d for update skip locked"
                                    .formatted(SCHEMA, table, id))
                    .next();
        } catch (SQLException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
