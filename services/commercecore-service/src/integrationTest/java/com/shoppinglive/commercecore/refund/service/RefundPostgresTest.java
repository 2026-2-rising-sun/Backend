package com.shoppinglive.commercecore.refund.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.shoppinglive.commercecore.refund.dto.*;
import com.shoppinglive.commercecore.refund.entity.*;
import com.shoppinglive.commercecore.refund.exception.RefundConflictException;
import com.shoppinglive.commercecore.refund.repository.*;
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
                com.shoppinglive.commercecore.order.entity.OrderItem.class
            })
    @EnableJpaRepositories(basePackageClasses = RefundRequestRepository.class)
    @Import(RefundService.class)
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

    @Autowired RefundService refunds;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean RefundPaymentAccess payments;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE orders, order_item, refund_request, refund_item");
        jdbc.update(
                """
                INSERT INTO orders(id, member_id, order_number, request_key, is_cart_order, status, total_amount,
                    discount_amount, expires_at, created_at, updated_at)
                VALUES (1,'member','ord','key',false,'PAID',13000,4000,now(),now(),now())
                """);
        jdbc.update(
                """
                INSERT INTO order_item(id,order_id,quantity,unit_price,discount_amount,sku_id,member_coupon_id,
                    product_version,status,created_at,updated_at)
                VALUES (10,1,3,4000,4000,100,'A',1,'PAID',now(),now()),
                       (20,1,1,1000,0,200,'B',1,'PAID',now(),now())
                """);
        when(payments.requireRefundableApproval("member", "ord"))
                .thenReturn(Instant.now().minusSeconds(30));
    }

    private RefundCommand command(String key, RefundCommand.Item... items) {
        return new RefundCommand("member", "ord", key, List.of(items));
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
        when(payments.requireRefundableApproval("member", "ord"))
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
}
