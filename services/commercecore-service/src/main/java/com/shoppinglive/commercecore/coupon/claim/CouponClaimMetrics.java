package com.shoppinglive.commercecore.coupon.claim;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * 비동기 접수의 미발급률과 적체를 보는 지표.
 *
 * <p>미발급률은 {@code (accepted - processed{result="issued"}) / accepted}로 큐가 빈 뒤 계산한다. couponId 태그는
 * 측정용이라 쿠폰 수가 많은 운영에서는 빼야 한다.
 */
@Component
public class CouponClaimMetrics {
    static final String MODE = "streams";

    public enum Rejection {
        DUPLICATE("duplicate"),
        QUEUE_UNAVAILABLE("queue_unavailable");

        private final String tag;

        Rejection(String tag) {
            this.tag = tag;
        }
    }

    public enum Result {
        ISSUED("issued"),
        ALREADY_ISSUED("already_issued"),
        SOLD_OUT("sold_out"),
        ENDED("ended"),
        FAILED("failed");

        private final String tag;

        Result(String tag) {
            this.tag = tag;
        }
    }

    private final MeterRegistry registry;
    // 스크레이프마다 Redis를 부르지 않도록 회수 작업이 잰 값을 보관한다. 재지 못하면 0으로 숨기지 않고 NaN이다.
    private volatile double streamLength = Double.NaN;
    private volatile double pendingCount = Double.NaN;

    public CouponClaimMetrics(MeterRegistry registry) {
        this.registry = registry;
        Gauge.builder("commercecore.coupon.claim.backlog", this, metrics -> metrics.streamLength)
                .description("쿠폰 신청 스트림에 남은 메시지 수(XLEN). 처리된 메시지는 지우므로 미처리와 처리 중의 합이다")
                .tags("mode", MODE, "type", "length")
                .register(registry);
        Gauge.builder("commercecore.coupon.claim.backlog", this, metrics -> metrics.pendingCount)
                .description("읽었지만 ACK되지 않은 쿠폰 신청 수(XPENDING)")
                .tags("mode", MODE, "type", "pending")
                .register(registry);
    }

    void accepted(String couponId) {
        Counter.builder("commercecore.coupon.claim.accepted")
                .tags("couponId", couponId, "mode", MODE)
                .register(registry)
                .increment();
    }

    void rejected(String couponId, Rejection reason) {
        Counter.builder("commercecore.coupon.claim.rejected")
                .tags("couponId", couponId, "reason", reason.tag, "mode", MODE)
                .register(registry)
                .increment();
    }

    /** 처리 결과를 세고, 접수부터 지금(발급 커밋 뒤)까지 걸린 시간을 남긴다. */
    void processed(CouponClaimRequest request, Result result) {
        Counter.builder("commercecore.coupon.claim.processed")
                .tags("couponId", request.couponId(), "result", result.tag, "mode", MODE)
                .register(registry)
                .increment();
        Timer.builder("commercecore.coupon.claim.wait")
                .tags("result", result.tag, "mode", MODE)
                .register(registry)
                .record(Duration.between(request.acceptedAt(), Instant.now()));
    }

    /** 메시지를 읽지 못해 쿠폰을 알 수 없는 실패는 couponId를 unknown으로 센다. */
    void failedUnreadable() {
        Counter.builder("commercecore.coupon.claim.processed")
                .tags("couponId", "unknown", "result", Result.FAILED.tag, "mode", MODE)
                .register(registry)
                .increment();
    }

    void backlog(long length, long pending) {
        streamLength = length;
        pendingCount = pending;
    }

    void backlogUnknown() {
        streamLength = Double.NaN;
        pendingCount = Double.NaN;
    }
}
