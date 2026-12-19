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
 * 쿠폰 받기를 접수만 하고 발급은 {@link CouponClaimKafkaWorker}에 맡긴다.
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
    private final CouponClaimMetrics couponClaimMetrics;

    /**
     * @param issuedMemberCouponId 이미 받은 쿠폰이면 그 ID, 새로 접수했으면 null
     */
    public record Receipt(String couponId, String issuedMemberCouponId) {
        public boolean alreadyIssued() {
            return issuedMemberCouponId != null;
        }
    }

    /**
     * 이미 받은 쿠폰을 기간 확인보다 먼저 돌려준다. 동기 발급의 {@code claim}도 기존 쿠폰을 기간과 상관없이 돌려줬다.
     *
     * @throws CouponNotFoundException 쿠폰이 없다. 큐에 넣지 않는다.
     * @throws CouponNotClaimableException 발급 기간 밖이다. 소진은 여기서 판단하지 않는다.
     * @throws CouponClaimUnavailableException 큐에 넣지 못했다.
     */
    public Receipt accept(UUID memberId, String couponId) {
        CouponDefinition definition =
                couponDefinitionRepository
                        .findById(couponId)
                        .orElseThrow(() -> new CouponNotFoundException(couponId));
        var issued = memberCouponRepository.findByCouponIdAndMemberId(couponId, memberId);
        if (issued.isPresent()) {
            couponClaimMetrics.rejected(couponId, CouponClaimMetrics.RejectReason.DUPLICATE);
            return new Receipt(couponId, issued.get().getId());
        }
        if (!definition.isClaimPeriod(Instant.now())) {
            throw new CouponNotClaimableException(
                    CouponNotClaimableException.Reason.OUTSIDE_PERIOD);
        }

        try {
            couponClaimKafkaProducer.send(
                    new CouponClaimRequest(couponId, memberId, Instant.now()));
        } catch (CouponClaimUnavailableException unavailable) {
            couponClaimMetrics.rejected(
                    couponId, CouponClaimMetrics.RejectReason.QUEUE_UNAVAILABLE);
            throw unavailable;
        }
        couponClaimMetrics.accepted(couponId);
        return new Receipt(couponId, null);
    }
}
