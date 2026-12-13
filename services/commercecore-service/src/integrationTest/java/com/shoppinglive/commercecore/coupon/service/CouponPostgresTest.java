package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.shoppinglive.commercecore.coupon.dto.*;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.repository.CouponDefinitionRepository;
import com.shoppinglive.commercecore.sku.dto.SellerSkuView;
import com.shoppinglive.commercecore.sku.exception.SkuOwnershipConflictException;
import com.shoppinglive.commercecore.sku.service.SkuService;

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

import java.sql.DriverManager;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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
    @Import({CouponRegistrationService.class, CouponClaimService.class})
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
}
