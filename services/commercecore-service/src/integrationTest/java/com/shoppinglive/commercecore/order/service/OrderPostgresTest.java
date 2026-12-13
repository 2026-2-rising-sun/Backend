package com.shoppinglive.commercecore.order.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.shoppinglive.commercecore.cart.dto.CartItemView;
import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.service.CartService;
import com.shoppinglive.commercecore.coupon.dto.*;
import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.client.catalog.CatalogProductVersionClient;
import com.shoppinglive.commercecore.order.dto.*;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.event.SkuSnapshotOutbox;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.sql.DriverManager;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.*;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.*;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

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
    static void properties(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", () -> URL);
        p.add("spring.datasource.username", () -> USER);
        p.add("spring.datasource.password", () -> PASSWORD);
        p.add("spring.flyway.schemas", () -> SCHEMA);
        p.add("spring.datasource.hikari.schema", () -> SCHEMA);
    }

    @AfterAll
    static void removeSchema() throws Exception {
        try (var connection = DriverManager.getConnection(URL, USER, PASSWORD);
                var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
        }
    }

    @Autowired OrderService orders;
    @Autowired SkuService skus;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean CatalogProductVersionClient catalog;
    @MockitoBean SkuSnapshotOutbox outbox;
    @MockitoBean CouponRedemptionService coupons;
    @MockitoBean CartService carts;
    final UUID memberId = UUID.randomUUID();
    final String memberCouponId = UUID.randomUUID().toString();
    final long sku = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE - 1);

    @BeforeEach
    void setup() {
        skus.registerSku(sku, 8, "seller", 1000, 10);
        when(catalog.exists(8, 7)).thenReturn(true);
        when(coupons.reserve(eq(memberId), anyList()))
                .thenAnswer(
                        i -> {
                            List<CouponItemSelection> selected = i.getArgument(1);
                            return selected.stream()
                                    .map(
                                            s ->
                                                    new CouponItemDiscount(
                                                            s.itemId(), s.memberCouponId(), 100))
                                    .toList();
                        });
    }

    CreateOrderCommand command(int qty) {
        return new CreateOrderCommand(
                memberId,
                "same",
                false,
                List.of(new CreateOrderCommand.Item(sku, 7, qty, memberCouponId)),
                1000L * qty - 100);
    }

    @Test
    @DisplayName("두 개 주문을 세 개로 재전송해도 최초 구매 조건과 예약 한 번을 유지한다")
    void replay() {
        var first = orders.createOrder(command(2));
        assertThat(orders.createOrder(command(3))).isEqualTo(first);
        assertThat(first.items().getFirst().productVersion()).isEqualTo(7);
        assertThat(skus.getSellerSku(sku, "seller").reserved()).isEqualTo(2);
        verify(catalog).exists(8, 7);
        verify(coupons).reserve(eq(memberId), anyList());
    }

    @Test
    @DisplayName("동시 최초 요청 두 건이 같은 주문 한 건을 반환한다")
    void concurrentReplay() throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<OrderView> submit =
                    () -> {
                        start.await();
                        return orders.createOrder(command(2));
                    };
            var one = pool.submit(submit);
            var two = pool.submit(submit);
            start.countDown();
            assertThat(one.get(10, TimeUnit.SECONDS)).isEqualTo(two.get(10, TimeUnit.SECONDS));
        }
        assertThat(skus.getSellerSku(sku, "seller").reserved()).isEqualTo(2);
    }

    @Test
    @DisplayName("두 번째 SKU 재고 부족이면 앞 품목 예약과 주문 저장도 롤백한다")
    void rollbackStock() {
        skus.registerSku(sku + 1, 8, "seller", 1000, 1);
        var lines =
                List.of(
                        new CreateOrderCommand.Item(sku, 7, 2, null),
                        new CreateOrderCommand.Item(sku + 1, 7, 2, null));
        assertThatThrownBy(
                        () ->
                                orders.createOrder(
                                        new CreateOrderCommand(
                                                memberId, "same", false, lines, 4000)))
                .isInstanceOf(RuntimeException.class);
        assertThat(skus.getSellerSku(sku, "seller").reserved()).isZero();
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from orders where member_id=?",
                                Long.class,
                                memberId.toString()))
                .isZero();
    }

    @Test
    @DisplayName("없는 상품 버전 및 Catalog 조회 실패는 주문과 예약을 남기지 않는다")
    void catalogFailure() {
        when(catalog.exists(8, 7)).thenReturn(false).thenThrow(new IllegalStateException("조회 실패"));
        assertThatThrownBy(() -> orders.createOrder(command(2)))
                .isInstanceOf(
                        com.shoppinglive.commercecore.order.exception
                                .ProductVersionNotFoundException.class);
        assertThatThrownBy(() -> orders.createOrder(command(2)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(skus.getSellerSku(sku, "seller").reserved()).isZero();
    }

    @Test
    @DisplayName("같은 발급 쿠폰을 다른 주문 품목에 중복 연결하면 예약도 롤백한다")
    void uniqueCoupon() {
        orders.createOrder(command(2));
        var other = new CreateOrderCommand(memberId, "other", false, command(2).items(), 1900);
        assertThatThrownBy(() -> orders.createOrder(other))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(skus.getSellerSku(sku, "seller").reserved()).isEqualTo(2);
    }

    @Autowired OrderPaymentService payments;

    @Test
    @DisplayName("장바구니에 없거나 수량이 달라진 SKU는 주문과 재고 예약을 만들지 않는다")
    void cartOrderRejectsMissingOrChangedSku() {
        CreateOrderCommand.Item line = new CreateOrderCommand.Item(sku, 7, 2, null);
        CreateOrderCommand command =
                new CreateOrderCommand(memberId, "cart", true, List.of(line), 2000);
        when(carts.listItems(memberId)).thenReturn(List.of(new CartItemView(sku + 1, 2)));
        assertThatThrownBy(() -> orders.createOrder(command))
                .isInstanceOf(CartItemNotFoundException.class);

        when(carts.listItems(memberId)).thenReturn(List.of(new CartItemView(sku, 3)));
        assertThatThrownBy(() -> orders.createOrder(command))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("장바구니 수량이 변경되었습니다.");
        assertThat(skus.getSellerSku(sku, "seller").reserved()).isZero();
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
        List<CreateOrderCommand.Item> lines =
                java.util.stream.LongStream.rangeClosed(1, 101)
                        .mapToObj(id -> new CreateOrderCommand.Item(id, 7, 1, null))
                        .toList();
        assertThatThrownBy(
                        () ->
                                orders.createOrder(
                                        new CreateOrderCommand(
                                                memberId, "cart", true, lines, 101000)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("장바구니 주문은 최대 100개 SKU를 선택할 수 있습니다.");
        verifyNoInteractions(carts);
        assertThat(skus.getSellerSku(sku, "seller").reserved()).isZero();
    }

    @Test
    @DisplayName("장바구니 주문의 중복 승인으로 재고·쿠폰·장바구니를 두 번 변경하지 않는다")
    void cartApprovalOnce() {
        when(carts.listItems(memberId))
                .thenReturn(List.of(new CartItemView(sku, 2), new CartItemView(sku + 1, 1)));
        CreateOrderCommand.Item line = new CreateOrderCommand.Item(sku, 7, 2, memberCouponId);
        long id =
                orders.createOrder(
                                new CreateOrderCommand(memberId, "cart", true, List.of(line), 1900))
                        .id();
        payments.startApproval(id);
        assertThat(payments.confirmApproval(id)).isEqualTo(Order.Status.PAID);
        payments.confirmApproval(id);
        verify(carts).removeItems(memberId, List.of(sku));
        verify(coupons).confirmUse(memberId, List.of(memberCouponId));
        assertThat(skus.getSellerSku(sku, "seller").reserved()).isZero();
        assertThat(skus.getSellerSku(sku, "seller").available()).isEqualTo(8);
    }

    @Test
    @DisplayName("승인 기한 뒤 도착한 성공은 보상 대기 후 확정 결과에 한 번만 예약을 해제한다")
    void lateApproval() {
        long id = orders.createOrder(command(2)).id();
        payments.startApproval(id);
        jdbc.update("update orders set processing_expires_at=clock_timestamp() where id=?", id);
        assertThat(payments.confirmApproval(id)).isEqualTo(Order.Status.COMPENSATION_PENDING);
        payments.processDeadline(id);
        assertThat(payments.confirmApproval(id)).isEqualTo(Order.Status.COMPENSATION_PENDING);
        verify(coupons, never()).confirmUse(any(UUID.class), anyList());
        assertThat(skus.getSellerSku(sku, "seller").reserved()).isEqualTo(2);
        verify(coupons, never()).release(any(UUID.class), anyList());
        payments.completeCompensation(id);
        payments.completeCompensation(id);
        verify(coupons).release(memberId, List.of(memberCouponId));
        assertThat(skus.getSellerSku(sku, "seller").available()).isEqualTo(10);
        assertThat(
                        jdbc.queryForObject(
                                "select member_coupon_id from order_item where order_id=?",
                                String.class,
                                id))
                .isNull();
    }

    @Test
    @DisplayName("승인을 시작하지 않은 주문은 10분 기한에 만료되고 중복 처리에도 예약을 한 번만 해제한다")
    void duplicateExpiration() throws Exception {
        var order = orders.createOrder(command(2));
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
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> payments.processDeadline(id));
            var b = pool.submit(() -> payments.processDeadline(id));
            a.get(10, TimeUnit.SECONDS);
            b.get(10, TimeUnit.SECONDS);
        }
        assertThat(queries.getOrder(memberId, order.orderNumber()).status())
                .isEqualTo(Order.Status.EXPIRED);
        assertThat(skus.getSellerSku(sku, "seller").reserved()).isZero();
        verify(coupons).release(memberId, List.of(memberCouponId));
        assertThat(skus.getSellerSku(sku, "seller").available()).isEqualTo(10);
    }

    @Autowired OrderQueryService queries;
    @Autowired OrderRefundService refunds;
    @Autowired org.springframework.transaction.support.TransactionTemplate transactions;

    @Test
    @DisplayName("품목 성공 누계로 부분·전량 환불을 조회하고 헤더 결제 상태와 당시 할인을 보존한다")
    void queryRefundProgress() {
        var order = orders.createOrder(command(2));
        long itemId = order.items().getFirst().id();
        payments.startApproval(order.id());
        payments.confirmApproval(order.id());
        transactions.executeWithoutResult(
                tx -> {
                    var locked = refunds.lockItems(memberId, order.orderNumber(), List.of(itemId));
                    assertThat(locked.getFirst().memberCouponId()).isEqualTo(memberCouponId);
                    refunds.recordRefund(itemId, 1);
                });
        assertThat(queries.getOrder(memberId, order.orderNumber()).refundStatus())
                .isEqualTo("PARTIALLY_REFUNDED");
        transactions.executeWithoutResult(tx -> refunds.recordRefund(itemId, 2));
        var completed = queries.getOrder(memberId, order.orderNumber());
        assertThat(completed.refundStatus()).isEqualTo("REFUNDED");
        assertThat(completed.status()).isEqualTo(Order.Status.PAID);
        assertThat(completed.items().getFirst().discountAmount()).isEqualTo(100);
        assertThat(
                        jdbc.queryForObject(
                                "select member_coupon_id from order_item where id=?",
                                String.class,
                                itemId))
                .isNull();
        assertThatThrownBy(() -> queries.getOrder(UUID.randomUUID(), order.orderNumber()))
                .isInstanceOf(NoSuchElementException.class);
    }

    @Test
    @DisplayName("SKU 단가가 바뀐 주문서는 예약 시점 가격으로 검증하고 전체를 롤백한다")
    void rejectsStalePrice() {
        skus.changePrice(sku, "seller", 1200);
        assertThatThrownBy(() -> orders.createOrder(command(2)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("결제 금액");
        assertThat(skus.getSellerSku(sku, "seller").reserved()).isZero();
        var refreshed = new CreateOrderCommand(memberId, "same", false, command(2).items(), 2300);
        assertThat(orders.createOrder(refreshed).items().getFirst().unitPrice()).isEqualTo(1200);
    }
}
