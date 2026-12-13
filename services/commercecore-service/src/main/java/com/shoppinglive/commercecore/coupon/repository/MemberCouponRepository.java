package com.shoppinglive.commercecore.coupon.repository;

import com.shoppinglive.commercecore.coupon.entity.MemberCoupon;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface MemberCouponRepository extends JpaRepository<MemberCoupon, String> {
    Optional<MemberCoupon> findByCouponIdAndMemberId(String couponId, String memberId);
}
