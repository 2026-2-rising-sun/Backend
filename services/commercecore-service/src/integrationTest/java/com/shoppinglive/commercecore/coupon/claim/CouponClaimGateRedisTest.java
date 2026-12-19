package com.shoppinglive.commercecore.coupon.claim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.shoppinglive.commercecore.coupon.claim.CouponClaimGate.Result;
import com.shoppinglive.commercecore.coupon.dto.RegisterCouponRequest;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

@Tag("redis")
@EnabledIfEnvironmentVariable(named = "COMMERCECORE_REDIS_TEST", matches = "1")
class CouponClaimGateRedisTest {
    private LettuceConnectionFactory connection;
    private StringRedisTemplate redis;
    private CouponClaimGate gate;
    private CouponDefinition coupon;

    @BeforeEach
    void connect() {
        connection =
                new LettuceConnectionFactory(
                        "127.0.0.1",
                        Integer.parseInt(
                                System.getenv().getOrDefault("COMMERCECORE_REDIS_PORT", "56379")));
        connection.afterPropertiesSet();
        redis = new StringRedisTemplate(connection);
        gate = new CouponClaimGate(redis);
        coupon = coupon(2);
    }

    @AfterEach
    void cleanUp() {
        redis.delete(CouponClaimGate.key(coupon.getCouponId()));
        connection.destroy();
    }

    @Test
    @DisplayName("[T052] 한도까지만 통과시키고 같은 회원은 중복으로, 되돌린 자리는 다음 회원에게 준다")
    void passesUpToLimitAndReusesReleasedSeat() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID third = UUID.randomUUID();
        Instant now = Instant.now();

        assertThat(gate.pass(coupon, first, now)).isEqualTo(Result.ACCEPTED);
        assertThat(gate.pass(coupon, first, now)).isEqualTo(Result.DUPLICATE);
        assertThat(gate.pass(coupon, second, now)).isEqualTo(Result.ACCEPTED);
        assertThat(gate.pass(coupon, third, now)).isEqualTo(Result.SOLD_OUT);

        // 처리 끝 표시는 자리를 유지하고, 되돌림은 자리를 비운다.
        gate.complete(coupon.getCouponId(), first);
        gate.release(coupon.getCouponId(), second);
        assertThat(gate.pass(coupon, first, now)).isEqualTo(Result.DUPLICATE);
        assertThat(gate.pass(coupon, third, now)).isEqualTo(Result.ACCEPTED);

        // 되돌린 회원에게 늦게 온 처리 끝 표시가 자리를 다시 차지하지 않는다.
        gate.complete(coupon.getCouponId(), second);
        String key = CouponClaimGate.key(coupon.getCouponId());
        assertThat(redis.opsForZSet().score(key, first.toString())).isZero();
        assertThat(redis.opsForZSet().score(key, second.toString())).isNull();
        assertThat(redis.opsForZSet().zCard(key)).isEqualTo(2);
        // 키는 쿠폰 사용 기한에 사라진다.
        assertThat(redis.getExpire(key)).isPositive();
    }

    @Test
    @DisplayName("[T052] 한도 100에 1,000명이 동시에 신청해도 100명만 통과한다")
    void passesOnlyLimitUnderConcurrentClaims() throws Exception {
        CouponDefinition limited = coupon(100);
        try (ExecutorService pool = Executors.newFixedThreadPool(32)) {
            List<Future<Result>> results = new ArrayList<>();
            for (int i = 0; i < 1000; i++) {
                results.add(
                        pool.submit(() -> gate.pass(limited, UUID.randomUUID(), Instant.now())));
            }
            long accepted = 0;
            for (Future<Result> result : results) {
                if (result.get() == Result.ACCEPTED) {
                    accepted++;
                }
            }
            assertThat(accepted).isEqualTo(100);
            assertThat(redis.opsForZSet().zCard(CouponClaimGate.key(limited.getCouponId())))
                    .isEqualTo(100);
        } finally {
            redis.delete(CouponClaimGate.key(limited.getCouponId()));
        }
    }

    @Test
    @DisplayName("[T052] Redis 키를 잃어도 DB 발급 수가 한도에 닿았으면 소진으로 막는다")
    void usesDatabaseIssuedCountWhenKeyIsLost() {
        coupon.issue(Instant.now());
        coupon.issue(Instant.now());

        assertThat(gate.pass(coupon, UUID.randomUUID(), Instant.now())).isEqualTo(Result.SOLD_OUT);
    }

    @Test
    @DisplayName("[T052] 오래 대기 중인 신청만 한 번 다시 보내고 처리 끝난 회원은 보내지 않는다")
    void resendsOnlyStalePendingClaims() {
        UUID stale = UUID.randomUUID();
        UUID fresh = UUID.randomUUID();
        UUID done = UUID.randomUUID();
        Instant acceptedAt = Instant.now().minus(Duration.ofMinutes(10));
        gate.pass(coupon, stale, acceptedAt);
        gate.pass(coupon, fresh, Instant.now());
        redis.opsForZSet().add(CouponClaimGate.key(coupon.getCouponId()), done.toString(), 0);
        CouponClaimKafkaProducer producer = mock(CouponClaimKafkaProducer.class);
        CouponClaimGateSweeper sweeper =
                new CouponClaimGateSweeper(redis, producer, Duration.ofMinutes(5));

        sweeper.resendStale();
        sweeper.resendStale();

        ArgumentCaptor<CouponClaimRequest> sent = ArgumentCaptor.forClass(CouponClaimRequest.class);
        verify(producer).send(sent.capture());
        assertThat(sent.getValue().couponId()).isEqualTo(coupon.getCouponId());
        assertThat(sent.getValue().memberId()).isEqualTo(stale);
        assertThat(sent.getValue().acceptedAt().toEpochMilli())
                .isEqualTo(acceptedAt.toEpochMilli());
    }

    @Test
    @DisplayName("[T052] Redis에 연결할 수 없으면 확인 없이 통과시킨다")
    void bypassesWhenRedisIsUnavailable() {
        LettuceConnectionFactory down = new LettuceConnectionFactory("127.0.0.1", 1);
        down.afterPropertiesSet();
        try {
            CouponClaimGate unavailable = new CouponClaimGate(new StringRedisTemplate(down));
            assertThat(unavailable.pass(coupon, UUID.randomUUID(), Instant.now()))
                    .isEqualTo(Result.BYPASSED);
        } finally {
            down.destroy();
        }
    }

    private static CouponDefinition coupon(int limit) {
        Instant now = Instant.now();
        return new CouponDefinition(
                UUID.randomUUID(),
                new RegisterCouponRequest(
                        "정액 할인",
                        2000,
                        limit,
                        now.minusSeconds(60),
                        now.plusSeconds(3600),
                        now.plusSeconds(86400),
                        List.of(505L)),
                now);
    }
}
