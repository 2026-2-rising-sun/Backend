package com.shoppinglive.commercecore.coupon.controller;

import com.shoppinglive.commercecore.coupon.dto.CouponSettings;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.service.CouponCreationService;
import com.shoppinglive.commercecore.coupon.service.CouponManagementService;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SellerCouponController {
    private final CouponCreationService coupons;
    private final CouponManagementService management;

    public SellerCouponController(
            CouponCreationService coupons, CouponManagementService management) {
        this.coupons = coupons;
        this.management = management;
    }

    public record EditCoupon(
            @NotNull(message = "필수 값입니다.") @PositiveOrZero Long version,
            @NotNull(message = "필수 값입니다.") @Valid CouponSettings settings) {}

    @GetMapping("/v1/seller/coupons")
    public ApiResponse<CouponManagementService.Page> list(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(management.list(seller.memberId(), page, size));
    }

    @GetMapping("/v1/seller/coupons/{id}")
    public ApiResponse<CouponDefinition> get(
            @AuthenticationPrincipal AuthenticatedUser seller, @PathVariable String id) {
        return ApiResponse.ok(management.get(seller.memberId(), id));
    }

    @PatchMapping("/v1/seller/coupons/{id}")
    public ApiResponse<CouponDefinition> update(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @PathVariable String id,
            @Valid @RequestBody EditCoupon request) {
        return ApiResponse.ok(
                management.update(seller.memberId(), id, request.version(), request.settings()));
    }

    @PostMapping("/v1/seller/coupons")
    public ResponseEntity<ApiResponse<CouponDefinition>> create(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @Valid @RequestBody CouponSettings request) {
        return ResponseEntity.status(201)
                .body(ApiResponse.ok(coupons.create(seller.memberId(), request)));
    }
}
