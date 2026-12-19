package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.*;

import com.shoppinglive.commercecore.coupon.dto.RegisterCouponRequest;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.event.CouponInfoOutbox;
import com.shoppinglive.commercecore.coupon.repository.CouponDefinitionRepository;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.event.SkuSnapshotOutbox;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

/** 실험용 브랜치(#551 1단계)에서 락 없는 발급이 한도를 지키는지 실제 PostgreSQL로 측정한다. */
@Tag("postgres")
@SpringBootTest(
        classes = CouponNoLockPostgresTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "spring.jpa.hibernate.ddl-auto=validate",
            // 행사 부하 측정의 커넥션 수(30)에 맞춰 동시에 열리는 트랜잭션 수를 늘린다.
            "spring.datasource.hikari.maximum-pool-size=30"
        })
class CouponNoLockPostgresTest {
    private static final Logger log = LoggerFactory.getLogger(CouponNoLockPostgresTest.class);
    private static final UUID SELLER_ID = UUID.fromString("3f2a1c00-0000-4000-8000-000000000001");
    private static final int ISSUANCE_LIMIT = 100;
    private static final int MEMBER_COUNT = 1_000;

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
        DataSourceAutoConfiguration.class,
        JdbcTemplateAutoConfiguration.class,
        HibernateJpaAutoConfiguration.class,
        TransactionAutoConfiguration.class,
        FlywayAutoConfiguration.class
    })
    @EntityScan(basePackageClasses = {CouponDefinition.class, Sku.class})
    @EnableJpaRepositories(
            basePackageClasses = {CouponDefinitionRepository.class, SkuRepository.class})
    @Import({CouponRegistrationService.class, CouponClaimService.class, SkuService.class})
    static class Config {}

    @MockitoBean SkuSnapshotOutbox skuOutbox;
    @MockitoBean CouponInfoOutbox couponOutbox;

    private static final String SCHEMA =
            "coupon_nolock_test_" + UUID.randomUUID().toString().replace("-", "");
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
    @Autowired CouponClaimService claims;
    @Autowired SkuService skus;
    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName(
            "[COUPON-CLAIM-01] 잠금 없이 한도 100장 쿠폰에 회원 1,000명이 동시에 신청하면 보유 쿠폰 수와 발급 카운터를 측정값으로 남긴다")
    void measuresOverIssuanceWithoutLock() throws Exception {
        skus.registerSku(1, 100, SELLER_ID, 4000, 100);
        var now = Instant.now();
        String couponId =
                registration.registerCoupon(
                        SELLER_ID,
                        new RegisterCouponRequest(
                                "할인",
                                2000,
                                ISSUANCE_LIMIT,
                                now.minusSeconds(60),
                                now.plusSeconds(3600),
                                now.plusSeconds(7200),
                                List.of(1L)));

        var start = new CountDownLatch(1);
        var attempts = new ArrayList<Future<?>>();
        try (var pool = Executors.newFixedThreadPool(MEMBER_COUNT)) {
            for (int i = 0; i < MEMBER_COUNT; i++) {
                UUID memberId = UUID.randomUUID();
                attempts.add(
                        pool.submit(
                                () -> {
                                    start.await();
                                    return claims.claim(memberId, couponId);
                                }));
            }
            start.countDown();

            int succeeded = 0;
            Map<String, Integer> failuresByType = new TreeMap<>();
            for (var attempt : attempts) {
                try {
                    attempt.get(60, TimeUnit.SECONDS);
                    succeeded++;
                } catch (ExecutionException failure) {
                    failuresByType.merge(failure.getCause().getClass().getName(), 1, Integer::sum);
                }
            }

            int memberCouponRows =
                    jdbc.queryForObject(
                            "select count(*) from member_coupon where coupon_id=?",
                            Integer.class,
                            couponId);
            int issuedCount =
                    jdbc.queryForObject(
                            "select issued_count from coupon_definition where coupon_id=?",
                            Integer.class,
                            couponId);
            log.info(
                    "[COUPON-CLAIM-01] 한도={}, 신청={}, 성공={}, 실패={}, member_coupon 행 수={},"
                            + " issued_count={}, 한도 초과={}, 카운터 차이={}",
                    ISSUANCE_LIMIT,
                    MEMBER_COUNT,
                    succeeded,
                    failuresByType,
                    memberCouponRows,
                    issuedCount,
                    Math.max(0, memberCouponRows - ISSUANCE_LIMIT),
                    memberCouponRows - issuedCount);

            // 초과 발급 여부는 단정하지 않는다. 락이 없어도 항상 성립하는 사실만 확인한다.
            assertThat(
                            succeeded
                                    + failuresByType.values().stream()
                                            .mapToInt(Integer::intValue)
                                            .sum())
                    .isEqualTo(MEMBER_COUNT);
            assertThat(memberCouponRows).isEqualTo(succeeded);
            assertThat(memberCouponRows).isGreaterThanOrEqualTo(issuedCount);
            assertThat(issuedCount).isBetween(1, ISSUANCE_LIMIT);
        }
    }
}
