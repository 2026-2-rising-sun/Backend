package com.shoppinglive.commercecore.coupon.repository;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface CouponDefinitionRepository extends JpaRepository<CouponDefinition, String> {
    @Lock(PESSIMISTIC_WRITE)
    Optional<CouponDefinition> findLockedByCouponId(String couponId);
}
