package com.shoppinglive.commercecore.coupon.dto;

import java.util.List;

public record SellerCouponPageResponse(
        List<SellerCouponResponse> items, int page, int size, long totalElements) {}
