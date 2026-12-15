package com.shoppinglive.commercecore.order.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.shoppinglive.commercecore.cart.dto.CartItemView;
import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.service.CartService;
import com.shoppinglive.commercecore.coupon.dto.CouponItemDiscount;
import com.shoppinglive.commercecore.coupon.dto.CouponItemSelection;
import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.client.catalog.CatalogProductVersionClient;
import com.shoppinglive.commercecore.order.dto.CreateOrderCommand;
import com.shoppinglive.commercecore.order.dto.OrderView;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderRefundStatus;
import com.shoppinglive.commercecore.order.exception.CartQuantityChangedException;
import com.shoppinglive.commercecore.order.exception.OrderAmountChangedException;
import com.shoppinglive.commercecore.order.exception.OrderNotFoundException;
import com.shoppinglive.commercecore.order.exception.ProductVersionNotFoundException;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.event.SkuSnapshotOutbox;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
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
import org.springframework.transaction.support.TransactionTemplate;

@Tag("postgres")
@SpringBootTest(
        classes = OrderPostgresTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.jpa.hibernate.ddl-auto=validate")
class OrderPostgresTest {
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
        DataSourceAutoConfiguration.class,
        JdbcTemplateAutoConfiguration.class,
        HibernateJpaAutoConfiguration.class,
        TransactionAutoConfiguration.class,
        FlywayAutoConfiguration.class
    })
    @EntityScan(basePackageClasses = {Order.class, Sku.class})
    @EnableJpaRepositories(basePackageClasses = {OrderRepository.class, SkuRepository.class})
    @Import({
        OrderService.class,
        OrderPaymentService.class,
        OrderQueryService.class,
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

    @Autowired OrderService orders;
    @Autowired OrderPaymentService payments;
    @Autowired OrderRepository orderRepository;
    @Autowired OrderQueryService queries;
    @Autowired OrderRefundService refunds;
    @Autowired SkuService skus;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @MockitoBean CatalogProductVersionClient catalog;
    @MockitoBean SkuSnapshotOutbox outbox;
    @MockitoBean CouponRedemptionService coupons;
    @MockitoBean CartService carts;
    final UUID memberId = UUID.randomUUID();
    final String memberCouponId = UUID.randomUUID().toString();
    final long skuId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE - 1);

    @BeforeEach
    void registerSkuAndStubExternalResults() {
        skus.registerSku(skuId, 8, "seller", 1000, 10);
        when(catalog.exists(8, 7)).thenReturn(true);
        when(coupons.reserve(eq(memberId), anyList()))
                .thenAnswer(
                        invocation -> {
                            List<CouponItemSelection> selections = invocation.getArgument(1);
                            return selections.stream()
                                    .map(
                                            selection ->
                                                    new CouponItemDiscount(
                                                            selection.itemId(),
                                                            selection.memberCouponId(),
                                                            100))
                                    .toList();
                        });
    }

    CreateOrderCommand command(int quantity) {
        return new CreateOrderCommand(
                memberId,
                "same",
                false,
                List.of(new CreateOrderCommand.Item(skuId, 7, quantity, memberCouponId)),
                1000L * quantity - 100);
    }

    @Test
    @DisplayName("두 개 주문을 세 개로 재전송해도 최초 구매 조건과 예약 한 번을 유지한다")
    void returnsFirstOrderWhenSameKeyIsResent() {
        OrderView first = orders.createOrder(command(2));
        assertThat(orders.createOrder(command(3))).isEqualTo(first);
        assertThat(first.items().getFirst().productVersion()).isEqualTo(7);
        assertThat(skus.getSellerSku(skuId, "seller").reserved()).isEqualTo(2);
        verify(catalog).exists(8, 7);
        verify(coupons).reserve(eq(memberId), anyList());
    }

    @Test
    @DisplayName("같은 키로 품목이 빈 요청을 재전송해도 최초 주문을 반환한다")
    void returnsFirstOrderWhenResentItemsAreInvalid() {
        OrderView first = orders.createOrder(command(2));
        CreateOrderCommand resent = new CreateOrderCommand(memberId, "same", false, List.of(), 0);
        assertThat(orders.createOrder(resent)).isEqualTo(first);
    }

    @Test
    @DisplayName("동시 최초 요청 두 건이 같은 주문 한 건을 반환한다")
    void createsOneOrderForConcurrentFirstRequests() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<OrderView> submit =
                    () -> {
                        start.await();
                        return orders.createOrder(command(2));
                    };
            Future<OrderView> firstRequest = pool.submit(submit);
            Future<OrderView> secondRequest = pool.submit(submit);
            start.countDown();
            assertThat(firstRequest.get(10, TimeUnit.SECONDS))
                    .isEqualTo(secondRequest.get(10, TimeUnit.SECONDS));
        }
        assertThat(skus.getSellerSku(skuId, "seller").reserved()).isEqualTo(2);
    }

    @Test
    @DisplayName("두 번째 SKU 재고 부족이면 앞 품목 예약과 주문 저장도 롤백한다")
    void rollsBackWhenLaterSkuIsOutOfStock() {
        skus.registerSku(skuId + 1, 8, "seller", 1000, 1);
        List<CreateOrderCommand.Item> requestedItems =
                List.of(
                        new CreateOrderCommand.Item(skuId, 7, 2, null),
                        new CreateOrderCommand.Item(skuId + 1, 7, 2, null));
        assertThatThrownBy(
                        () ->
                                orders.createOrder(
                                        new CreateOrderCommand(
                                                memberId, "same", false, requestedItems, 4000)))
                .isInstanceOf(RuntimeException.class);
        assertThat(skus.getSellerSku(skuId, "seller").reserved()).isZero();
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from orders where member_id=?",
                                Long.class,
                                memberId.toString()))
                .isZero();
    }

    @Test
    @DisplayName("없는 상품 버전 및 Catalog 조회 실패는 주문과 예약을 남기지 않는다")
    void leavesNothingWhenProductVersionCheckFails() {
        when(catalog.exists(8, 7)).thenReturn(false).thenThrow(new IllegalStateException("조회 실패"));
        assertThatThrownBy(() -> orders.createOrder(command(2)))
                .isInstanceOf(ProductVersionNotFoundException.class);
        assertThatThrownBy(() -> orders.createOrder(command(2)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(skus.getSellerSku(skuId, "seller").reserved()).isZero();
    }

    @Test
    @DisplayName("같은 발급 쿠폰을 다른 주문 품목에 중복 연결하면 예약도 롤백한다")
    void rejectsCouponLinkedToAnotherOrderItem() {
        orders.createOrder(command(2));
        CreateOrderCommand other =
                new CreateOrderCommand(memberId, "other", false, command(2).items(), 1900);
        assertThatThrownBy(() -> orders.createOrder(other))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(skus.getSellerSku(skuId, "seller").reserved()).isEqualTo(2);
    }

    @Test
    @DisplayName("장바구니에 없거나 수량이 달라진 SKU는 주문과 재고 예약을 만들지 않는다")
    void rejectsMissingOrChangedCartSku() {
        CreateOrderCommand.Item requestedItem = new CreateOrderCommand.Item(skuId, 7, 2, null);
        CreateOrderCommand command =
                new CreateOrderCommand(memberId, "cart", true, List.of(requestedItem), 2000);
        when(carts.listItems(memberId)).thenReturn(List.of(new CartItemView(skuId + 1, 2)));
        assertThatThrownBy(() -> orders.createOrder(command))
                .isInstanceOf(CartItemNotFoundException.class);

        when(carts.listItems(memberId)).thenReturn(List.of(new CartItemView(skuId, 3)));
        assertThatThrownBy(() -> orders.createOrder(command))
                .isInstanceOf(CartQuantityChangedException.class);
        assertThat(skus.getSellerSku(skuId, "seller").reserved()).isZero();
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from orders where member_id = ?",
                                Long.class,
                                memberId.toString()))
                .isZero();
    }

    @Test
    @DisplayName("장바구니 주문에 SKU가 101개면 조회와 예약 전에 거절한다")
    void rejectsMoreThanOneHundredCartSkus() {
        List<CreateOrderCommand.Item> requestedItems =
                LongStream.rangeClosed(1, 101)
                        .mapToObj(id -> new CreateOrderCommand.Item(id, 7, 1, null))
                        .toList();
        assertThatThrownBy(
                        () ->
                                orders.createOrder(
                                        new CreateOrderCommand(
                                                memberId, "cart", true, requestedItems, 101000)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("장바구니 주문은 최대 100개 SKU를 선택할 수 있습니다.");
        verifyNoInteractions(carts);
        assertThat(skus.getSellerSku(skuId, "seller").reserved()).isZero();
    }

    @Test
    @DisplayName("장바구니 주문의 중복 승인으로 재고·쿠폰·장바구니를 두 번 변경하지 않는다")
    void completesCartPurchaseOnceForDuplicateApproval() {
        when(carts.listItems(memberId))
                .thenReturn(List.of(new CartItemView(skuId, 2), new CartItemView(skuId + 1, 1)));
        CreateOrderCommand.Item requestedItem =
                new CreateOrderCommand.Item(skuId, 7, 2, memberCouponId);
        long id =
                orders.createOrder(
                                new CreateOrderCommand(
                                        memberId, "cart", true, List.of(requestedItem), 1900))
                        .id();
        payments.startApproval(id);
        assertThat(payments.confirmApproval(id)).isEqualTo(Order.Status.PAID);
        payments.confirmApproval(id);
        verify(carts).removeItems(memberId, List.of(skuId));
        verify(coupons).confirmUse(memberId, List.of(memberCouponId));
        assertThat(skus.getSellerSku(skuId, "seller").reserved()).isZero();
        assertThat(skus.getSellerSku(skuId, "seller").available()).isEqualTo(8);
    }

    @Test
    @DisplayName("승인 기한 뒤 도착한 성공은 보상 대기 후 확정 결과에 한 번만 예약을 해제한다")
    void keepsReservationsUntilLateApprovalIsCompensated() {
        long id = orders.createOrder(command(2)).id();
        payments.startApproval(id);
        jdbc.update("update orders set processing_expires_at=clock_timestamp() where id=?", id);
        assertThat(payments.confirmApproval(id)).isEqualTo(Order.Status.COMPENSATION_PENDING);
        payments.processDeadline(id);
        assertThat(payments.confirmApproval(id)).isEqualTo(Order.Status.COMPENSATION_PENDING);
        verify(coupons, never()).confirmUse(any(UUID.class), anyList());
        assertThat(skus.getSellerSku(skuId, "seller").reserved()).isEqualTo(2);
        verify(coupons, never()).release(any(UUID.class), anyList());
        payments.completeCompensation(id);
        payments.completeCompensation(id);
        verify(coupons).release(memberId, List.of(memberCouponId));
        assertThat(skus.getSellerSku(skuId, "seller").available()).isEqualTo(10);
        assertThat(
                        jdbc.queryForObject(
                                "select member_coupon_id from order_item where order_id=?",
                                String.class,
                                id))
                .isNull();
    }

    @Test
    @DisplayName("승인을 시작하지 않은 주문은 10분 기한에 만료되고 중복 처리에도 예약을 한 번만 해제한다")
    void releasesReservationsOnceForDuplicateExpiration() throws Exception {
        OrderView order = orders.createOrder(command(2));
        long id = order.id();
        assertThat(
                        jdbc.queryForObject(
                                "select expires_at = created_at + interval '10 minutes' from orders where id=?",
                                Boolean.class,
                                id))
                .isTrue();
        payments.processDeadline(id);
        assertThat(queries.getOrder(memberId, order.orderNumber()).status())
                .isEqualTo(Order.Status.PENDING);
        jdbc.update("update orders set expires_at=clock_timestamp() where id=?", id);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> firstRun = pool.submit(() -> payments.processDeadline(id));
            Future<?> secondRun = pool.submit(() -> payments.processDeadline(id));
            firstRun.get(10, TimeUnit.SECONDS);
            secondRun.get(10, TimeUnit.SECONDS);
        }
        assertThat(queries.getOrder(memberId, order.orderNumber()).status())
                .isEqualTo(Order.Status.EXPIRED);
        assertThat(skus.getSellerSku(skuId, "seller").reserved()).isZero();
        verify(coupons).release(memberId, List.of(memberCouponId));
        assertThat(skus.getSellerSku(skuId, "seller").available()).isEqualTo(10);
    }

    @Test
    @DisplayName("품목 성공 누계로 부분·전량 환불을 조회하고 헤더 결제 상태와 당시 할인을 보존한다")
    void showsRefundProgressFromItemTotals() {
        OrderView order = orders.createOrder(command(2));
        long itemId = order.items().getFirst().id();
        payments.startApproval(order.id());
        payments.confirmApproval(order.id());
        transactions.executeWithoutResult(
                tx -> {
                    List<OrderRefundService.Item> lockedItems =
                            refunds.lockItems(memberId, order.orderNumber(), List.of(itemId));
                    assertThat(lockedItems.getFirst().memberCouponId()).isEqualTo(memberCouponId);
                    refunds.recordRefund(itemId, 1);
                });
        assertThat(queries.getOrder(memberId, order.orderNumber()).refundStatus())
                .isEqualTo(OrderRefundStatus.PARTIALLY_REFUNDED);
        transactions.executeWithoutResult(tx -> refunds.recordRefund(itemId, 2));
        OrderView completed = queries.getOrder(memberId, order.orderNumber());
        assertThat(completed.refundStatus()).isEqualTo(OrderRefundStatus.REFUNDED);
        assertThat(completed.status()).isEqualTo(Order.Status.PAID);
        assertThat(completed.items().getFirst().discountAmount()).isEqualTo(100);
        assertThat(
                        jdbc.queryForObject(
                                "select member_coupon_id from order_item where id=?",
                                String.class,
                                itemId))
                .isNull();
        assertThatThrownBy(() -> queries.getOrder(UUID.randomUUID(), order.orderNumber()))
                .isInstanceOf(OrderNotFoundException.class);
    }

    @Test
    @DisplayName("SKU 단가가 바뀐 주문서는 예약 시점 가격으로 검증하고 전체를 롤백한다")
    void rejectsStalePrice() {
        skus.changePrice(skuId, "seller", 1200);
        assertThatThrownBy(() -> orders.createOrder(command(2)))
                .isInstanceOf(OrderAmountChangedException.class);
        assertThat(skus.getSellerSku(skuId, "seller").reserved()).isZero();
        CreateOrderCommand refreshed =
                new CreateOrderCommand(memberId, "same", false, command(2).items(), 2300);
        assertThat(orders.createOrder(refreshed).items().getFirst().unitPrice()).isEqualTo(1200);
    }

    @Test
    @DisplayName("쿠폰 할인으로 결제 금액이 0원이면 주문과 재고 예약을 만들지 않는다")
    void rejectsZeroPaymentAmount() {
        when(coupons.reserve(eq(memberId), anyList()))
                .thenAnswer(
                        invocation -> {
                            List<CouponItemSelection> selections = invocation.getArgument(1);
                            CouponItemSelection selection = selections.getFirst();
                            return List.of(
                                    new CouponItemDiscount(
                                            selection.itemId(), selection.memberCouponId(), 2000));
                        });
        CreateOrderCommand free =
                new CreateOrderCommand(memberId, "free", false, command(2).items(), 0);
        assertThatThrownBy(() -> orders.createOrder(free))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("결제 금액은 1원 이상이어야 합니다.");
        assertThat(skus.getSellerSku(skuId, "seller").reserved()).isZero();
        assertThat(orderRepository.findByMemberIdAndRequestKey(memberId, "free")).isEmpty();
    }

    @Test
    @DisplayName("이미 만료된 주문의 승인 시작과 승인 확정은 예외 없이 EXPIRED를 반환한다")
    void returnsExpiredForAlreadyExpiredOrder() {
        long id = orders.createOrder(command(2)).id();
        jdbc.update("update orders set expires_at=clock_timestamp() where id=?", id);
        payments.processDeadline(id);
        assertThat(payments.startApproval(id)).isEqualTo(Order.Status.EXPIRED);
        assertThat(payments.confirmApproval(id)).isEqualTo(Order.Status.EXPIRED);
        verify(coupons).release(memberId, List.of(memberCouponId));
        assertThat(skus.getSellerSku(skuId, "seller").available()).isEqualTo(10);
    }

    @Test
    @DisplayName("앞 주문의 처리가 실패해도 200건을 넘는 만료 주문을 한 번의 실행에서 모두 처리한다")
    void expiresEveryDueOrderInOneRun() {
        long failingId = orders.createOrder(command(2)).id();
        jdbc.update("update orders set expires_at=clock_timestamp() where id=?", failingId);
        doThrow(new IllegalStateException("쿠폰 해제 실패"))
                .when(coupons)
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

        new OrderDeadlineScheduler(orderRepository, payments).processDueOrders();

        assertThat(countOrders("EXPIRED")).isEqualTo(401);
        assertThat(countOrders("PENDING")).isEqualTo(1);
        assertThat(skus.getSellerSku(skuId, "seller").reserved()).isEqualTo(2);
        jdbc.update("delete from orders where id=?", failingId);
    }

    @Test
    @DisplayName("환불 품목을 잠가도 주문 행은 잠그지 않고 같은 품목의 동시 환불만 기다리게 한다")
    void locksOnlyOrderItemsForRefund() {
        OrderView order = orders.createOrder(command(2));
        long itemId = order.items().getFirst().id();
        payments.startApproval(order.id());
        payments.confirmApproval(order.id());
        transactions.executeWithoutResult(
                tx -> {
                    assertThat(refunds.lockItems(memberId, order.orderNumber(), List.of(itemId)))
                            .hasSize(1);
                    assertThat(lockableFromAnotherConnection("orders", order.id())).isTrue();
                    assertThat(lockableFromAnotherConnection("order_item", itemId)).isFalse();
                });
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
