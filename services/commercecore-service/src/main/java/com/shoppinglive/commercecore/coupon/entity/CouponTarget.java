package com.shoppinglive.commercecore.coupon.entity;

import jakarta.persistence.*;
import java.io.Serializable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "coupon_target")
@IdClass(CouponTarget.Key.class)
@Getter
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
