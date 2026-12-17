package com.shoppinglive.commercecore.coupon.repository;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface CouponDefinitionRepository extends JpaRepository<CouponDefinition, String> {
    @Lock(PESSIMISTIC_WRITE)
    Optional<CouponDefinition> findLockedByCouponId(String couponId);

    Page<CouponDefinition> findBySellerIdOrderByCreatedAtDescCouponIdAsc(
            UUID sellerId, Pageable pageable);

    List<CouponDefinition> findByCouponIdGreaterThanAndEndsAtGreaterThanOrderByCouponId(
            String afterId, Instant now, Limit limit);

    @Query(
            """
            select d from CouponDefinition d
            where d.startsAt <= :now and d.endsAt > :now and d.issuedCount < d.issuanceLimit
              and not exists (
                  select 1 from MemberCoupon m
                  where m.couponId = d.couponId and m.memberId = :memberId)
            order by d.endsAt, d.couponId
            """)
    List<CouponDefinition> findClaimable(UUID memberId, Instant now, Pageable pageable);

    /** 잠금을 기다린 뒤에도 현재 시각으로 발급 기간을 판단하도록 트랜잭션 시작 시각을 쓰지 않는다. */
    @Query(value = "select clock_timestamp()", nativeQuery = true)
    Instant databaseTime();
}
