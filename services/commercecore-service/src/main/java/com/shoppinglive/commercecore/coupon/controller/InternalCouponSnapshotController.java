package com.shoppinglive.commercecore.coupon.controller;

import com.shoppinglive.commercecore.coupon.dto.CouponDisplaySnapshot;
import com.shoppinglive.commercecore.coupon.dto.CouponSnapshotPage;
import com.shoppinglive.commercecore.coupon.service.CouponSnapshotService;
import com.shoppinglive.common.core.ApiResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Catalog가 이벤트를 놓쳤을 때 쿠폰 표시 정보를 맞추려고 주기적으로 호출한다. */
@RestController
@RequestMapping("/v1/internal/coupon-snapshots")
@RequiredArgsConstructor
public class InternalCouponSnapshotController {
    private final CouponSnapshotService couponSnapshotService;

    @GetMapping
    public ApiResponse<CouponSnapshotPage> list(
            @RequestParam(defaultValue = "") String afterId,
            @RequestParam(defaultValue = "100") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(couponSnapshotService.listSnapshots(afterId, size));
    }

    @GetMapping("/{couponId}")
    public ApiResponse<CouponDisplaySnapshot> get(@PathVariable String couponId) {
        return ApiResponse.ok(couponSnapshotService.getSnapshot(couponId));
    }
}
