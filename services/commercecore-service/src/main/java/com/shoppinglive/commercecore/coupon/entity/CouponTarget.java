package com.shoppinglive.commercecore.coupon.entity;

import jakarta.persistence.*;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Entity
@Table(name = "coupon_target")
@IdClass(CouponTarget.Key.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CouponTarget {
    public record Key(String couponId, long skuId) implements Serializable {}

    @Id private String couponId;
    @Id private long skuId;

    public CouponTarget(String couponId, long skuId) {
        this.couponId = couponId;
        this.skuId = skuId;
    }
}
