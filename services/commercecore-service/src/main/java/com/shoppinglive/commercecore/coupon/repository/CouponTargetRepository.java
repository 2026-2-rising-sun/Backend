package com.shoppinglive.commercecore.coupon.repository;

import com.shoppinglive.commercecore.coupon.entity.CouponTarget;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CouponTargetRepository extends JpaRepository<CouponTarget, CouponTarget.Key> {}
