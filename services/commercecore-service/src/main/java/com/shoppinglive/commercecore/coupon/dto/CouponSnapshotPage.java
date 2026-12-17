package com.shoppinglive.commercecore.coupon.dto;

import java.util.List;

/** 다음 페이지가 없으면 nextCursor는 null이다. */
public record CouponSnapshotPage(
        List<CouponDisplaySnapshot> items, String nextCursor, boolean hasNext) {}
