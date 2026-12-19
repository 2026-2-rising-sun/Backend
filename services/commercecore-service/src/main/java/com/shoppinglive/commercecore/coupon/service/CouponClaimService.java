package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.coupon.dto.CouponClaimResult;
import com.shoppinglive.commercecore.coupon.entity.MemberCoupon;
import com.shoppinglive.commercecore.coupon.event.CouponInfoOutbox;
import com.shoppinglive.commercecore.coupon.exception.CouponNotFoundException;
import com.shoppinglive.commercecore.coupon.repository.*;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

@Service
@RequiredArgsConstructor
public class CouponClaimService {
    private final CouponDefinitionRepository couponDefinitionRepository;
    private final MemberCouponRepository memberCouponRepository;
    private final CouponInfoOutbox couponInfoOutbox;

    @Transactional
    public CouponClaimResult claim(UUID memberId, String couponId) {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");
        // 실험용 브랜치(#551 1단계): 락이 없을 때 초과 발급이 나는지 재려고 잠그지 않고 조회한다.
        var definition =
                couponDefinitionRepository
                        .findById(couponId)
                        .orElseThrow(() -> new CouponNotFoundException(couponId));
        var existing = memberCouponRepository.findByCouponIdAndMemberId(couponId, memberId);
        if (existing.isPresent()) {
            return new CouponClaimResult(existing.get().getId(), false);
        }
        Instant now = couponDefinitionRepository.databaseTime();
        definition.issue(now);
        var issued = memberCouponRepository.save(new MemberCoupon(couponId, memberId, now));
        couponInfoOutbox.recordIssued(definition, issued);
        return new CouponClaimResult(issued.getId(), true);
    }
}
