package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;

import com.shoppinglive.commercecore.config.RedissonConfiguration;
import com.shoppinglive.commercecore.coupon.dto.RegisterCouponRequest;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.entity.MemberCoupon;
import com.shoppinglive.commercecore.coupon.event.CouponInfoOutbox;
import com.shoppinglive.commercecore.coupon.exception.CouponClaimBusyException;
import com.shoppinglive.commercecore.coupon.repository.CouponDefinitionRepository;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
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
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 실제 Redis 락과 PostgreSQL 트랜잭션의 순서를 확인한다. 격리된 Redis와 PostgreSQL이 모두 필요하다. */
@Tag("redis")
@EnabledIfEnvironmentVariable(named = "COMMERCECORE_REDIS_TEST", matches = "1")
@SpringBootTest(
        classes = CouponClaimLockRedisTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "spring.jpa.hibernate.ddl-auto=validate",
            "commercecore.coupon.claim-lock.wait="
                    + CouponClaimLockRedisTest.LOCK_WAIT_MILLIS
                    + "ms"
        })
class CouponClaimLockRedisTest {
    static final long LOCK_WAIT_MILLIS = 1500;
    private static final UUID SELLER_ID = UUID.fromString("3f2a1c00-0000-4000-8000-000000000001");
    private static final String SCHEMA =
            "coupon_lock_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String URL = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
    private static final String USER = System.getenv("COMMERCECORE_TEST_POSTGRES_USER");
    private static final String PASSWORD = System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD");
    private static final String REDIS_PORT =
            System.getenv().getOrDefault("COMMERCECORE_REDIS_PORT", "56379");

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
    @Import({RedissonConfiguration.class, CouponClaimService.class, CouponClaimLock.class})
    static class Config {}

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> URL);
        properties.add("spring.datasource.username", () -> USER);
        properties.add("spring.datasource.password", () -> PASSWORD);
        properties.add("spring.datasource.hikari.schema", () -> SCHEMA);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
        properties.add(
                "commercecore.coupon.claim-lock.redis-address",
                () -> "redis://localhost:" + REDIS_PORT);
    }

    @AfterAll
    static void dropSchema() throws Exception {
        try (var connection = DriverManager.getConnection(URL, USER, PASSWORD);
                var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @MockitoBean CouponInfoOutbox couponInfoOutbox;
    @Autowired CouponClaimLock couponClaimLock;
    @Autowired CouponDefinitionRepository couponDefinitionRepository;
    @Autowired RedissonClient redissonClient;
    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("[COUPON-CLAIM-05] 락을 가진 요청이 커밋한 뒤에 락이 풀리고, 다음 요청은 그 뒤에야 커밋된 발급 수를 읽는다")
    void nextClaimReadsIssuedCountOnlyAfterCommit() throws Exception {
        String couponId = registerCoupon(2);
        UUID firstMember = UUID.randomUUID();
        UUID secondMember = UUID.randomUUID();
        var firstInTransaction = new CountDownLatch(1);
        var finishFirst = new CountDownLatch(1);
        Map<UUID, Integer> issuedCountByMember = new ConcurrentHashMap<>();
        Map<UUID, Boolean> lockHeldAfterCommitByMember = new ConcurrentHashMap<>();
        RLock lock = redissonClient.getLock(CouponClaimLock.lockKey(couponId));
        // 발급 트랜잭션 안에서 불리는 outbox 기록 시점에 첫 요청을 멈추고, 커밋 직후 락을 아직 가졌는지 기록한다.
        doAnswer(
                        invocation -> {
                            CouponDefinition definition = invocation.getArgument(0);
                            MemberCoupon issued = invocation.getArgument(1);
                            UUID member = issued.getMemberId();
                            issuedCountByMember.put(member, definition.getIssuedCount());
                            TransactionSynchronizationManager.registerSynchronization(
                                    new TransactionSynchronization() {
                                        @Override
                                        public void afterCommit() {
                                            lockHeldAfterCommitByMember.put(
                                                    member, lock.isHeldByCurrentThread());
                                        }
                                    });
                            if (member.equals(firstMember)) {
                                firstInTransaction.countDown();
                                assertThat(finishFirst.await(10, TimeUnit.SECONDS)).isTrue();
                            }
                            return null;
                        })
                .when(couponInfoOutbox)
                .recordIssued(any(), any());

        try (var pool = Executors.newFixedThreadPool(2)) {
            var firstClaim = pool.submit(() -> couponClaimLock.claim(firstMember, couponId));
            assertThat(firstInTransaction.await(10, TimeUnit.SECONDS)).isTrue();
            var secondClaim = pool.submit(() -> couponClaimLock.claim(secondMember, couponId));

            // 두 번째 요청이 DB에 들어왔다면 쿠폰 행 잠금을 기다리는 세션이 보인다.
            Thread.sleep(LOCK_WAIT_MILLIS / 3);
            assertThat(secondClaim).isNotDone();
            assertThat(sessionsWaitingForRowLock()).isZero();
            assertThat(issuedCount(couponId)).isZero();

            finishFirst.countDown();
            assertThat(firstClaim.get(10, TimeUnit.SECONDS).created()).isTrue();
            assertThat(secondClaim.get(10, TimeUnit.SECONDS).created()).isTrue();
        }

        assertThat(lockHeldAfterCommitByMember)
                .containsEntry(firstMember, true)
                .containsEntry(secondMember, true);
        assertThat(issuedCountByMember)
                .containsEntry(firstMember, 1)
                .containsEntry(secondMember, 2);
        assertThat(issuedCount(couponId)).isEqualTo(2);
        assertThat(lock.isLocked()).isFalse();
    }

    @Test
    @DisplayName(
            "[COUPON-CLAIM-06] 다른 요청이 대기 한도보다 오래 락을 가지면 CouponClaimBusyException으로 끝나고 발급하지 않는다")
    void rejectsClaimWhenLockWaitExceeded() throws Exception {
        String couponId = registerCoupon(2);
        RLock lock = redissonClient.getLock(CouponClaimLock.lockKey(couponId));
        lock.lock();
        try (var pool = Executors.newSingleThreadExecutor()) {
            long startedAt = System.nanoTime();
            var claim = pool.submit(() -> couponClaimLock.claim(UUID.randomUUID(), couponId));

            assertThatThrownBy(() -> claim.get(10, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(CouponClaimBusyException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - startedAt))
                    .isGreaterThanOrEqualTo(Duration.ofMillis(LOCK_WAIT_MILLIS));
        } finally {
            lock.unlock();
        }

        assertThat(issuedCount(couponId)).isZero();
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from member_coupon where coupon_id=?",
                                Integer.class,
                                couponId))
                .isZero();
        verifyNoInteractions(couponInfoOutbox);
    }

    private String registerCoupon(int issuanceLimit) {
        Instant now = Instant.now();
        var request =
                new RegisterCouponRequest(
                        "선착순 할인",
                        2000,
                        issuanceLimit,
                        now.minusSeconds(60),
                        now.plusSeconds(3600),
                        now.plusSeconds(7200),
                        List.of(1L));
        return couponDefinitionRepository
                .save(new CouponDefinition(SELLER_ID, request, now))
                .getCouponId();
    }

    private int issuedCount(String couponId) {
        return jdbc.queryForObject(
                "select issued_count from coupon_definition where coupon_id=?",
                Integer.class,
                couponId);
    }

    private int sessionsWaitingForRowLock() {
        return jdbc.queryForObject(
                "select count(*) from pg_stat_activity"
                        + " where datname = current_database() and wait_event_type = 'Lock'",
                Integer.class);
    }
}
