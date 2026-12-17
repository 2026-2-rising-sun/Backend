package com.shoppinglive.commercecore.coupon.repository;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import com.shoppinglive.commercecore.coupon.entity.MemberCoupon;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface MemberCouponRepository extends JpaRepository<MemberCoupon, String> {
    Optional<MemberCoupon> findByCouponIdAndMemberId(String couponId, UUID memberId);

    @Lock(PESSIMISTIC_WRITE)
    Optional<MemberCoupon> findLockedByIdAndMemberId(String id, UUID memberId);

    List<MemberCoupon> findByMemberIdOrderByCreatedAtDescIdAsc(UUID memberId, Pageable pageable);

    Optional<MemberCoupon> findByIdAndMemberId(String id, UUID memberId);
}
