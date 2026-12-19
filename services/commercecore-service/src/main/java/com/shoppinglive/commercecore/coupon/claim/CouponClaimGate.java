package com.shoppinglive.commercecore.coupon.claim;

import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 접수 전에 Redis에서 수량과 중복을 먼저 확인해 발급될 수 있는 신청만 큐에 넣는다. 판단용 사본이고 최종 한도·회원당 한 장은 워커가 DB에서 다시 확인한다.
 *
 * <p>쿠폰마다 ZSet 하나({@code commercecore:coupon:{couponId}:claimed})에 통과한 회원을 둔다. 점수가 접수 시각(ms)이면 발급
 * 대기 중이고, 0이면 워커 처리가 끝났다(발급 또는 소진). 키에 없으면 아직 통과하지 않은 회원이다. 통과 인원은 항상 "처리 끝 + 대기 중"이다.
 */
@Component
@Slf4j
public class CouponClaimGate {
    /** 워커 처리가 끝난 회원의 점수. 접수 시각(ms)은 항상 1 이상이라 대기 중과 겹치지 않는다. */
    static final String DONE = "0";

    private static final RedisScript<String> PASS = passScript();
    // 이미 있는 회원만 처리 끝으로 바꾼다. 되돌림으로 빠진 회원을 다시 넣지 않는다.
    private static final RedisScript<Long> COMPLETE =
            new DefaultRedisScript<>(
                    "return redis.call('ZADD', KEYS[1], 'XX', 'CH', ARGV[2], ARGV[1])", Long.class);

    public enum Result {
        ACCEPTED,
        DUPLICATE,
        SOLD_OUT,
        /** Redis를 쓸 수 없어 확인 없이 통과시켰다. 5단계처럼 접수하고 워커가 판단한다. */
        BYPASSED
    }

    private final StringRedisTemplate redis;

    public CouponClaimGate(StringRedisTemplate redis) {
        this.redis = redis;
    }

    static String key(String couponId) {
        return "commercecore:coupon:" + couponId + ":claimed";
    }

    /** 통과하면 회원을 대기 중으로 기록한다. 큐에 넣지 못하면 {@link #release}로 되돌린다. */
    public Result pass(CouponDefinition definition, UUID memberId, Instant now) {
        try {
            String result =
                    redis.execute(
                            PASS,
                            List.of(key(definition.getCouponId())),
                            memberId.toString(),
                            String.valueOf(definition.getIssuanceLimit()),
                            String.valueOf(definition.getIssuedCount()),
                            String.valueOf(now.toEpochMilli()),
                            String.valueOf(definition.getExpiresAt().toEpochMilli()));
            return Result.valueOf(result);
        } catch (DataAccessException unavailable) {
            log.warn(
                    "쿠폰 수량 확인 생략 couponId={} type={}",
                    definition.getCouponId(),
                    unavailable.getClass().getSimpleName());
            return Result.BYPASSED;
        }
    }

    /** 워커가 발급했거나 이미 발급됐거나 소진으로 끝냈다. 자리는 돌려주지 않는다. */
    public void complete(String couponId, UUID memberId) {
        quietly(
                "처리 끝 표시",
                couponId,
                () -> redis.execute(COMPLETE, List.of(key(couponId)), memberId.toString(), DONE));
    }

    /** 발급하지 못해 자리를 돌려준다. 큐 전송 실패, 기간 종료, 재시도 소진(DLT)일 때 부른다. */
    public void release(String couponId, UUID memberId) {
        quietly(
                "자리 되돌림",
                couponId,
                () -> redis.opsForZSet().remove(key(couponId), memberId.toString()));
    }

    // 표시·되돌림이 실패해도 발급 결과는 이미 DB에 있다. 남은 대기 표시는 CouponClaimGateSweeper가 다시 보내 정리한다.
    private static void quietly(String action, String couponId, Runnable command) {
        try {
            command.run();
        } catch (DataAccessException failure) {
            log.warn(
                    "쿠폰 수량 {} 실패 couponId={} type={}",
                    action,
                    couponId,
                    failure.getClass().getSimpleName());
        }
    }

    private static RedisScript<String> passScript() {
        DefaultRedisScript<String> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("coupon/claim-gate.lua"));
        script.setResultType(String.class);
        return script;
    }
}
