package com.shoppinglive.commercecore.coupon.claim;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * {@link CouponClaimGate}에 대기 중으로 오래 남은 회원의 신청을 큐에 다시 보낸다. 202를 받았는데 워커 처리 표시가 없는 경우다(처리 끝 표시 실패,
 * 드문 메시지 유실).
 *
 * <p>다시 보내도 워커가 회원당 한 장만 발급하므로 두 번 발급하지 않는다. 앱 여러 대가 같은 회원을 동시에 보내지 않게, 점수를 지금 시각으로 바꾼 앱만 보낸다.
 */
@Component
@Slf4j
class CouponClaimGateSweeper {
    private static final String PATTERN = CouponClaimGate.key("*");
    private static final String PREFIX = "commercecore:coupon:";
    private static final String SUFFIX = ":claimed";
    private static final long BATCH = 500;
    // 읽은 뒤 점수가 그대로일 때만 지금 시각으로 바꾼다. 그사이 워커가 끝냈거나 다른 앱이 가져갔으면 0이다.
    private static final RedisScript<Long> TAKE =
            new DefaultRedisScript<>(
                    """
                    local score = redis.call('ZSCORE', KEYS[1], ARGV[1])
                    if score and score == ARGV[2] then
                      redis.call('ZADD', KEYS[1], 'XX', ARGV[3], ARGV[1])
                      return 1
                    end
                    return 0
                    """,
                    Long.class);

    private final StringRedisTemplate redis;
    private final CouponClaimKafkaProducer producer;
    private final Duration staleAfter;

    CouponClaimGateSweeper(
            StringRedisTemplate redis,
            CouponClaimKafkaProducer producer,
            @Value("${commercecore.coupon-claim.gate.stale-after}") Duration staleAfter) {
        this.redis = redis;
        this.producer = producer;
        this.staleAfter = staleAfter;
    }

    @Scheduled(fixedDelayString = "${commercecore.coupon-claim.gate.sweep-interval}")
    void resendStale() {
        try (Cursor<String> keys =
                redis.scan(ScanOptions.scanOptions().match(PATTERN).count(100).build())) {
            while (keys.hasNext()) {
                resend(keys.next());
            }
        } catch (RuntimeException failure) {
            log.warn("쿠폰 대기 신청 재전송 실패 type={}", failure.getClass().getSimpleName());
        }
    }

    private void resend(String key) {
        String couponId = key.substring(PREFIX.length(), key.length() - SUFFIX.length());
        long now = Instant.now().toEpochMilli();
        var stale =
                redis.opsForZSet()
                        .rangeByScoreWithScores(key, 1, now - staleAfter.toMillis(), 0, BATCH);
        if (stale == null) {
            return;
        }
        for (TypedTuple<String> member : stale) {
            String score = String.valueOf(member.getScore().longValue());
            Long taken =
                    redis.execute(
                            TAKE, List.of(key), member.getValue(), score, String.valueOf(now));
            if (taken == null || taken == 0) {
                continue;
            }
            // 보내지 못하면 다음 주기(대기 기준 시간 뒤)에 다시 시도한다.
            producer.send(
                    new CouponClaimRequest(
                            couponId,
                            UUID.fromString(member.getValue()),
                            Instant.ofEpochMilli(member.getScore().longValue())));
            log.info("쿠폰 대기 신청 재전송 couponId={}", couponId);
        }
    }
}
