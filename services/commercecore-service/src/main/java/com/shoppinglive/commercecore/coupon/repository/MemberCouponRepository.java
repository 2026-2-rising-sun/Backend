package com.shoppinglive.commercecore.coupon.repository;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import com.shoppinglive.commercecore.coupon.entity.MemberCoupon;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface MemberCouponRepository extends JpaRepository<MemberCoupon, String> {
    Optional<MemberCoupon> findByCouponIdAndMemberId(String couponId, String memberId);

    @Lock(PESSIMISTIC_WRITE)
    Optional<MemberCoupon> findLockedByIdAndMemberId(String id, String memberId);

    Optional<MemberCoupon> findByIdAndMemberId(String id, String memberId);
}
