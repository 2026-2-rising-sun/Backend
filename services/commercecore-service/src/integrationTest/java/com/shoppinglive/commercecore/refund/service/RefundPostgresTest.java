package com.shoppinglive.commercecore.refund.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.shoppinglive.commercecore.coupon.entity.MemberCoupon;
import com.shoppinglive.commercecore.coupon.repository.MemberCouponRepository;
import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.order.repository.OrderItemRepository;
import com.shoppinglive.commercecore.order.service.OrderRefundService;
import com.shoppinglive.commercecore.refund.dto.*;
import com.shoppinglive.commercecore.refund.entity.*;
import com.shoppinglive.commercecore.refund.exception.RefundConflictException;
import com.shoppinglive.commercecore.refund.repository.*;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.event.SkuSnapshotOutbox;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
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
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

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
        TransactionAutoConfiguration.class
    })
    @EntityScan(
            basePackageClasses = {
                RefundRequest.class,
                OrderItem.class,
                Sku.class,
                MemberCoupon.class
            })
    @EnableJpaRepositories(
            basePackageClasses = {
                RefundRequestRepository.class,
                OrderItemRepository.class,
                SkuRepository.class,
                MemberCouponRepository.class
            })
    @Import({
        RefundService.class,
        OrderRefundService.class,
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
    @MockitoBean RefundPaymentAccess payments;
    @MockitoBean SkuSnapshotOutbox snapshots;

    @BeforeEach
    void setUp() {
        jdbc.execute(
                "TRUNCATE orders, order_item, refund_request, refund_item, sku, member_coupon");
        jdbc.update(
                """
                INSERT INTO orders(id, member_id, order_number, request_key, is_cart_order, status, total_amount,
                    discount_amount, expires_at, created_at, updated_at)
                VALUES (1,?,'ord','key',false,'PAID',13000,4000,now(),now(),now())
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
        when(payments.requireRefundableApproval(memberId, "ord"))
                .thenReturn(Instant.now().minusSeconds(30));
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
    @DisplayName("같은 키는 입력 순서와 승인 기한에 관계없이 재조회하고 다른 내용은 거절한다")
    void replaysEquivalentSelection() {
        var first = refunds.requestRefund(command("same", item(10, 1), item(20, 1)));
        when(payments.requireRefundableApproval(memberId, "ord"))
                .thenReturn(Instant.now().minus(Duration.ofHours(168)));
        assertThat(refunds.requestRefund(command("same", item(20, 1), item(10, 1))))
                .isEqualTo(first);
        assertThatThrownBy(() -> refunds.requestRefund(command("same", item(10, 2))))
                .isInstanceOf(RefundConflictException.class);
        assertThatThrownBy(() -> refunds.requestRefund(command("late", item(10, 1))))
                .isInstanceOf(RefundConflictException.class);
        verify(payments).enqueue("ord", first.requestId(), 3667);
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
                new RefundPaymentResult("ord", receipt.requestId(), receipt.amount(), status));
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
                INSERT INTO orders(id,member_id,order_number,request_key,is_cart_order,status,total_amount,discount_amount,expires_at,created_at,updated_at)
                SELECT 2,member_id,'new-order','new-key',false,'PAID',total_amount,discount_amount,expires_at,now(),now() FROM orders WHERE id=1
                """);
        jdbc.update(
                """
                INSERT INTO order_item(id,order_id,quantity,unit_price,discount_amount,sku_id,member_coupon_id,product_version,status,created_at,updated_at)
                VALUES (30,2,1,4000,1000,100,'A',1,'PAID',now(),now())
                """);
        jdbc.update("UPDATE member_coupon SET status='USED' WHERE id='A'");
        apply(last, RefundStatus.SUCCEEDED);
        apply(two, RefundStatus.UNKNOWN);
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
    @DisplayName("미확정은 점유를 유지하고 확정 실패 뒤에는 실패한 수량과 금액만 풀린다")
    void holdsUntilFinalFailure() {
        var two = refunds.requestRefund(command("two", item(10, 2)));
        apply(two, RefundStatus.UNKNOWN);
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
        verify(payments).enqueue("ord", receipts.getFirst().requestId(), 3667);
    }

    @Test
    @DisplayName("주문번호·요청금액이 다르거나 성공 뒤 확정 실패가 도착하면 변경 없이 거절한다")
    void rejectsConflictingResult() {
        var receipt = refunds.requestRefund(command("one", item(10, 1)));
        assertThatThrownBy(
                        () ->
                                refunds.applyPaymentResult(
                                        new RefundPaymentResult(
                                                "other",
                                                receipt.requestId(),
                                                receipt.amount(),
                                                RefundStatus.SUCCEEDED)))
                .isInstanceOf(RefundConflictException.class);
        assertThatThrownBy(
                        () ->
                                refunds.applyPaymentResult(
                                        new RefundPaymentResult(
                                                "ord",
                                                receipt.requestId(),
                                                receipt.amount() + 1,
                                                RefundStatus.SUCCEEDED)))
                .isInstanceOf(RefundConflictException.class);
        assertThat(available(100)).isZero();
        apply(receipt, RefundStatus.SUCCEEDED);
        assertThatThrownBy(() -> apply(receipt, RefundStatus.FAILED))
                .isInstanceOf(RefundConflictException.class);
        assertThat(available(100)).isEqualTo(1);
    }

    @Test
    @DisplayName("전송 대상 기록에 실패하면 접수 전체가 롤백되고 같은 키로 다시 접수할 수 있다")
    void rollsBackEnqueueFailure() {
        doThrow(new IllegalStateException("전송 대상 기록 실패"))
                .doNothing()
                .when(payments)
                .enqueue(eq("ord"), anyLong(), eq(5334L));
        var cmd = command("retry", item(10, 2));
        assertThatThrownBy(() -> refunds.requestRefund(cmd))
                .isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refund_request", Integer.class))
                .isZero();
        assertThat(refunds.requestRefund(cmd).amount()).isEqualTo(5334L);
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
