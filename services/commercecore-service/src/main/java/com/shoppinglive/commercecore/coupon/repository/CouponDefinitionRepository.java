package com.shoppinglive.commercecore.coupon.repository;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface CouponDefinitionRepository extends JpaRepository<CouponDefinition, String> {
    @Lock(PESSIMISTIC_WRITE)
    Optional<CouponDefinition> findLockedByCouponId(String couponId);

    /** 잠금을 기다린 뒤에도 현재 시각으로 발급 기간을 판단하도록 트랜잭션 시작 시각을 쓰지 않는다. */
    @Query(value = "select clock_timestamp()", nativeQuery = true)
    Instant databaseTime();
}
