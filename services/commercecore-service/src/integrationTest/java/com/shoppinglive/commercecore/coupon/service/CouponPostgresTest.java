package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.shoppinglive.commercecore.coupon.dto.*;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.exception.InvalidCouponException;
import com.shoppinglive.commercecore.coupon.repository.CouponDefinitionRepository;
import com.shoppinglive.commercecore.sku.dto.SellerSkuView;
import com.shoppinglive.commercecore.sku.exception.SkuOwnershipConflictException;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
import org.springframework.transaction.support.TransactionTemplate;

@Tag("postgres")
@SpringBootTest(
        classes = CouponPostgresTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.jpa.hibernate.ddl-auto=validate")
class CouponPostgresTest {
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
        DataSourceAutoConfiguration.class,
        JdbcTemplateAutoConfiguration.class,
        HibernateJpaAutoConfiguration.class,
        TransactionAutoConfiguration.class,
        FlywayAutoConfiguration.class
    })
    @EntityScan(basePackageClasses = CouponDefinition.class)
    @EnableJpaRepositories(basePackageClasses = CouponDefinitionRepository.class)
    @Import({
        CouponRegistrationService.class,
        CouponClaimService.class,
        CouponRedemptionService.class
    })
    static class Config {
        @Bean
        SkuService skuService() {
            return mock(SkuService.class);
        }
    }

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
                "seller",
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
        for (long id : List.of(1L, 2L)) {
            when(skus.getSellerSku(id, "seller"))
                    .thenReturn(new SellerSkuView(id, id, 4000, 10, 0, false));
        }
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
        when(skus.getSellerSku(3, "seller"))
                .thenThrow(
                        new com.shoppinglive.commercecore.sku.exception
                                .SkuOwnershipConflictException(3));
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
                    List.of("first", "second").stream()
                            .map(
                                    member ->
                                            pool.submit(
                                                    () -> {
                                                        start.await(5, TimeUnit.SECONDS);
                                                        try {
                                                            claims.claim(member, id);
                                                            return member;
                                                        } catch (
                                                                com.shoppinglive.commercecore.coupon
                                                                                .exception
                                                                                .InvalidCouponException
                                                                        exhausted) {
                                                            return "";
                                                        }
                                                    }))
                            .toList();
            var winners = new ArrayList<String>();
            for (var attempt : attempts) {
                String member = attempt.get(10, TimeUnit.SECONDS);
                if (!member.isEmpty()) winners.add(member);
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
        return claims.claim("member", register(1, skuId)).memberCouponId();
    }

    private String status(String id) {
        return jdbc.queryForObject("select status from member_coupon where id=?", String.class, id);
    }

    @Test
    @DisplayName("품목별 한 장을 예약하고 품목 금액을 한도로 할인한다")
    void reservesAndConfirmsTwoItems() {
        String a = claimFor(1), b = claimFor(2);
        var items = List.of(shirt(a), hat(b));
        var discounts = redemption.preview("member", items);
        assertThat(discounts)
                .extracting(CouponItemDiscount::discountAmount)
                .containsExactly(2000L, 1200L);
        assertThat(status(a)).isEqualTo("AVAILABLE");
        tx.executeWithoutResult(
                s -> assertThat(redemption.reserve("member", items)).isEqualTo(discounts));
        tx.executeWithoutResult(s -> redemption.confirmUse("member", List.of(a, b)));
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
                                                        "member", List.of(shirt(a), hat(b)))))
                .isInstanceOf(InvalidCouponException.class);
        assertThat(status(a)).isEqualTo("AVAILABLE");
        assertThat(status(b)).isEqualTo("AVAILABLE");
        assertThatThrownBy(() -> redemption.preview("member", List.of(shirt(a), hat(a))))
                .isInstanceOf(InvalidCouponException.class);
        assertThatThrownBy(() -> redemption.preview("another", List.of(shirt(a))))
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
                                    s -> redemption.reserve("member", List.of(shirt(a))));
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
        tx.executeWithoutResult(s -> redemption.release("member", List.of(a)));
        assertThat(status(a)).isEqualTo("AVAILABLE");
        tx.executeWithoutResult(s -> redemption.reserve("member", List.of(shirt(a))));
        assertThat(status(a)).isEqualTo("RESERVED");
    }

    @Test
    @DisplayName("복원은 선택한 사용 쿠폰만 되돌리며 사용 기한과 발급 누계를 보존한다")
    void restoresOnlySelectedCoupon() {
        String a = claimFor(1), b = claimFor(2);
        var originalExpiry = expiry(a);
        tx.executeWithoutResult(
                s -> {
                    redemption.reserve("member", List.of(shirt(a), hat(b)));
                    redemption.confirmUse("member", List.of(a, b));
                });
        tx.executeWithoutResult(s -> redemption.restore("member", List.of(a)));
        assertThat(status(a)).isEqualTo("AVAILABLE");
        assertThat(status(b)).isEqualTo("USED");
        assertThat(expiry(a)).isEqualTo(originalExpiry);
        assertThat(
                        jdbc.queryForObject(
                                "select issued_count from coupon_definition where coupon_id=(select coupon_id from member_coupon where id=?)",
                                Integer.class,
                                a))
                .isOne();
        tx.executeWithoutResult(s -> redemption.reserve("member", List.of(shirt(a))));
        tx.executeWithoutResult(s -> redemption.restore("member", List.of(b)));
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
                    redemption.reserve("member", List.of(shirt(a)));
                    redemption.confirmUse("member", List.of(a));
                });
        assertThatThrownBy(
                        () ->
                                tx.executeWithoutResult(
                                        s -> {
                                            redemption.restore("member", List.of(a));
                                            throw new IllegalStateException("품목 연결 해제 실패");
                                        }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(status(a)).isEqualTo("USED");
    }

    @Test
    @DisplayName("호출자 트랜잭션 없이 쿠폰 상태를 변경할 수 없다")
    void requiresCallerTransaction() {
        assertThatThrownBy(() -> redemption.restore("member", List.of()))
                .isInstanceOf(
                        org.springframework.transaction.IllegalTransactionStateException.class);
    }
}
