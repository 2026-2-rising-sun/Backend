package com.shoppinglive.commercecore.coupon.claim;

import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.exception.CouponClaimUnavailableException;
import com.shoppinglive.commercecore.coupon.exception.CouponNotClaimableException;
import com.shoppinglive.commercecore.coupon.exception.CouponNotFoundException;
import com.shoppinglive.commercecore.coupon.repository.CouponDefinitionRepository;
import com.shoppinglive.commercecore.coupon.repository.MemberCouponRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 쿠폰 받기를 접수만 하고 발급은 {@link CouponClaimKafkaWorker}에 맡긴다. 접수 전에 {@link CouponClaimGate}에서 수량과 중복을 먼저
 * 확인해, 발급될 수 있는 신청만 큐에 넣는다.
 *
 * <p>잠금 없이 짧게 읽기만 하고 트랜잭션을 열지 않는다. 브로커 응답을 기다리는 동안 DB 커넥션을 잡지 않기 위해서다. 한도·기간·회원당 한 장은 워커가 {@code
 * CouponClaimService.claim}에서 다시 확인한다.
 */
@Component
@RequiredArgsConstructor
public class CouponClaimIntake {
    private final CouponDefinitionRepository couponDefinitionRepository;
    private final MemberCouponRepository memberCouponRepository;
    private final CouponClaimKafkaProducer couponClaimKafkaProducer;
    private final CouponClaimGate couponClaimGate;
    private final CouponClaimMetrics couponClaimMetrics;

    public enum Outcome {
        ACCEPTED,
        /** 이미 접수했거나 받은 회원이다. Redis 확인에서 걸렸다. */
        ALREADY_REQUESTED,
        /** 이미 받은 쿠폰이 DB에 있다. Redis를 쓰지 못해 DB로 확인했을 때만 나온다. */
        ALREADY_ISSUED
    }

    /**
     * @param issuedMemberCouponId {@link Outcome#ALREADY_ISSUED}일 때 기존 쿠폰 ID
     */
    public record Receipt(String couponId, Outcome outcome, String issuedMemberCouponId) {}

    /**
     * 기간 밖이면 Redis를 보지 않고 거절한다. 이미 받은 회원도 기간이 끝나면 409다.
     *
     * @throws CouponNotFoundException 쿠폰이 없다. 큐에 넣지 않는다.
     * @throws CouponNotClaimableException 발급 기간 밖이거나 Redis 수량이 소진됐다.
     * @throws CouponClaimUnavailableException 큐에 넣지 못했다. 통과시킨 자리는 되돌렸다.
     */
    public Receipt accept(UUID memberId, String couponId) {
        CouponDefinition definition =
                couponDefinitionRepository
                        .findById(couponId)
                        .orElseThrow(() -> new CouponNotFoundException(couponId));
        Instant now = Instant.now();
        if (!definition.isClaimPeriod(now)) {
            throw new CouponNotClaimableException(
                    CouponNotClaimableException.Reason.OUTSIDE_PERIOD);
        }

        CouponClaimGate.Result gate = couponClaimGate.pass(definition, memberId, now);
        switch (gate) {
            case DUPLICATE -> {
                couponClaimMetrics.rejected(couponId, CouponClaimMetrics.RejectReason.DUPLICATE);
                return new Receipt(couponId, Outcome.ALREADY_REQUESTED, null);
            }
            case SOLD_OUT -> {
                couponClaimMetrics.rejected(couponId, CouponClaimMetrics.RejectReason.SOLD_OUT);
                throw new CouponNotClaimableException(CouponNotClaimableException.Reason.SOLD_OUT);
            }
            case BYPASSED -> {
                // Redis 없이 5단계처럼 접수한다. 이미 받은 회원만 DB로 걸러 기존 200을 지킨다.
                var issued = memberCouponRepository.findByCouponIdAndMemberId(couponId, memberId);
                if (issued.isPresent()) {
                    couponClaimMetrics.rejected(
                            couponId, CouponClaimMetrics.RejectReason.DUPLICATE);
                    return new Receipt(couponId, Outcome.ALREADY_ISSUED, issued.get().getId());
                }
            }
            case ACCEPTED -> {}
        }

        try {
            couponClaimKafkaProducer.send(new CouponClaimRequest(couponId, memberId, now));
        } catch (CouponClaimUnavailableException unavailable) {
            if (gate == CouponClaimGate.Result.ACCEPTED) {
                couponClaimGate.release(couponId, memberId);
            }
            couponClaimMetrics.rejected(
                    couponId, CouponClaimMetrics.RejectReason.QUEUE_UNAVAILABLE);
            throw unavailable;
        }
        couponClaimMetrics.accepted(couponId);
        return new Receipt(couponId, Outcome.ACCEPTED, null);
    }
}
