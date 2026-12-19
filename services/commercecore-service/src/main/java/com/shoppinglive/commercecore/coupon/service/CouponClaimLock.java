package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.coupon.dto.CouponClaimResult;
import com.shoppinglive.commercecore.coupon.exception.CouponClaimBusyException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 쿠폰마다 Redis 락을 잡고 그 안에서 발급 트랜잭션({@link CouponClaimService#claim})을 실행한다.
 *
 * <p>이 클래스는 트랜잭션 밖에 있어야 한다. 발급 트랜잭션이 커밋된 뒤에 락을 풀어야 다음 요청이 커밋 전 발급 수를 읽지 않는다. 대기 한도 안에 락을 얻지 못하면
 * 발급하지 않고 {@link CouponClaimBusyException}을 던진다.
 */
@Slf4j
@Component
public class CouponClaimLock {
    private final RedissonClient redissonClient;
    private final CouponClaimService couponClaimService;
    private final Duration wait;

    public CouponClaimLock(
            RedissonClient redissonClient,
            CouponClaimService couponClaimService,
            @Value("${commercecore.coupon.claim-lock.wait}") Duration wait) {
        this.redissonClient = redissonClient;
        this.couponClaimService = couponClaimService;
        this.wait = wait;
    }

    public CouponClaimResult claim(UUID memberId, String couponId) {
        RLock lock = redissonClient.getLock(lockKey(couponId));
        acquire(lock);
        try {
            return couponClaimService.claim(memberId, couponId);
        } finally {
            release(lock);
        }
    }

    static String lockKey(String couponId) {
        return "commercecore:coupon:" + couponId + ":claim-lock";
    }

    private void acquire(RLock lock) {
        try {
            // leaseTime을 주지 않아 watchdog이 락을 가진 동안 만료를 늘린다.
            if (!lock.tryLock(wait.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new CouponClaimBusyException();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CouponClaimBusyException();
        }
    }

    private static void release(RLock lock) {
        try {
            lock.unlock();
        } catch (RedisException | IllegalMonitorStateException failure) {
            // 발급 결과는 이미 커밋됐으니 응답을 실패로 바꾸지 않는다. 풀지 못한 락은 watchdog 갱신이 멈춰 만료된다.
            log.warn("쿠폰 발급 락 해제 실패 ({})", failure.getClass().getSimpleName());
        }
    }
}
