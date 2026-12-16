package com.shoppinglive.commercecore.coupon.repository;

import com.shoppinglive.commercecore.coupon.entity.CouponTarget;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CouponTargetRepository extends JpaRepository<CouponTarget, CouponTarget.Key> {
    List<CouponTarget> findByCouponIdInOrderBySkuId(Collection<String> couponIds);
}
