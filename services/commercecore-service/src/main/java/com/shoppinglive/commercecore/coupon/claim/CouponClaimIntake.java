package com.shoppinglive.commercecore.coupon.claim;

import com.shoppinglive.commercecore.coupon.claim.CouponClaimMetrics.Rejection;
import com.shoppinglive.commercecore.coupon.exception.CouponClaimUnavailableException;
import com.shoppinglive.commercecore.coupon.exception.CouponNotClaimableException;
import com.shoppinglive.commercecore.coupon.exception.CouponNotFoundException;
import com.shoppinglive.commercecore.coupon.repository.CouponDefinitionRepository;
import com.shoppinglive.commercecore.coupon.repository.MemberCouponRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 쿠폰 신청을 발급하지 않고 Redis 스트림에 넣는다. 한도·기간·회원당 한 장의 최종 판단은 워커가 부르는 {@code CouponClaimService}가 한다.
 *
 * <p>트랜잭션을 열지 않는다. 쿠폰과 보유 쿠폰을 잠금 없이 한 번씩 읽고, {@code XADD}를 기다리는 동안 DB 커넥션을 잡지 않는다.
 */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(CouponClaimStreamProperties.class)
public class CouponClaimIntake {
    private final CouponDefinitionRepository couponDefinitionRepository;
    private final MemberCouponRepository memberCouponRepository;
    private final StringRedisTemplate redisTemplate;
    private final CouponClaimStreamProperties properties;
    private final CouponClaimMetrics metrics;

    /**
     * @param issuedMemberCouponId 이미 받은 쿠폰이면 그 보유 쿠폰 ID, 새로 접수했으면 null
     */
    public record Receipt(String couponId, String issuedMemberCouponId) {
        public boolean alreadyIssued() {
            return issuedMemberCouponId != null;
        }
    }

    /**
     * 없는 쿠폰은 {@link CouponNotFoundException}, 발급 기간 밖이면 {@link CouponNotClaimableException}을 던진다.
     * 소진은 여기서 판단하지 않는다. {@code XADD}가 성공했을 때만 접수로 답하고, 실패하면 {@link
     * CouponClaimUnavailableException}을 던진다.
     */
    public Receipt accept(UUID memberId, String couponId) {
        var definition =
                couponDefinitionRepository
                        .findById(couponId)
                        .orElseThrow(() -> new CouponNotFoundException(couponId));
        // 기존 발급과 같이 이미 받은 쿠폰은 발급 기간이 끝났어도 기존 쿠폰을 돌려준다.
        var issued = memberCouponRepository.findByCouponIdAndMemberId(couponId, memberId);
        if (issued.isPresent()) {
            metrics.rejected(couponId, Rejection.DUPLICATE);
            return new Receipt(couponId, issued.get().getId());
        }
        Instant now = Instant.now();
        if (now.isBefore(definition.getStartsAt()) || !now.isBefore(definition.getEndsAt())) {
            throw new CouponNotClaimableException();
        }
        enqueue(new CouponClaimRequest(couponId, memberId, Instant.now()));
        metrics.accepted(couponId);
        return new Receipt(couponId, null);
    }

    private void enqueue(CouponClaimRequest request) {
        RecordId id;
        try {
            id =
                    redisTemplate
                            .opsForStream()
                            .add(
                                    StreamRecords.string(request.toStreamFields())
                                            .withStreamKey(properties.stream()));
        } catch (DataAccessException failure) {
            metrics.rejected(request.couponId(), Rejection.QUEUE_UNAVAILABLE);
            throw new CouponClaimUnavailableException(request.couponId(), failure);
        }
        if (id == null) {
            metrics.rejected(request.couponId(), Rejection.QUEUE_UNAVAILABLE);
            throw new CouponClaimUnavailableException(request.couponId(), null);
        }
    }
}
