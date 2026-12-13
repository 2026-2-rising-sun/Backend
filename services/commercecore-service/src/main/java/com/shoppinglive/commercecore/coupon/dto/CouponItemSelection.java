package com.shoppinglive.commercecore.coupon.dto;

public record CouponItemSelection(
        long itemId, long skuId, long unitPrice, int quantity, String memberCouponId) {}
