package com.shoppinglive.commercecore.coupon.service;

import com.shoppinglive.commercecore.coupon.dto.CouponClaimResult;
import com.shoppinglive.commercecore.coupon.entity.MemberCoupon;
import com.shoppinglive.commercecore.coupon.exception.InvalidCouponException;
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
    private final CouponDefinitionRepository definitions;
    private final MemberCouponRepository coupons;

    @Transactional
    public CouponClaimResult claim(UUID memberId, String couponId) {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");
        var definition =
                definitions
                        .findLockedByCouponId(couponId)
                        .orElseThrow(() -> new InvalidCouponException("쿠폰을 찾을 수 없습니다."));
        var existing = coupons.findByCouponIdAndMemberId(couponId, memberId);
        if (existing.isPresent()) {
            return new CouponClaimResult(existing.get().getId(), false);
        }
        Instant now = Instant.now();
        definition.issue(now);
        var issued = coupons.save(new MemberCoupon(couponId, memberId, now));
        return new CouponClaimResult(issued.getId(), true);
    }
}
