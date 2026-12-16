package com.shoppinglive.commercecore.coupon.controller;

import com.shoppinglive.commercecore.coupon.dto.RegisterCouponRequest;
import com.shoppinglive.commercecore.coupon.dto.SellerCouponPageResponse;
import com.shoppinglive.commercecore.coupon.dto.SellerCouponResponse;
import com.shoppinglive.commercecore.coupon.service.CouponQueryService;
import com.shoppinglive.commercecore.coupon.service.CouponRegistrationService;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 등록한 쿠폰은 수정할 수 없다. */
@RestController
@RequestMapping("/v1/seller/coupons")
@RequiredArgsConstructor
public class SellerCouponController {
    private final CouponRegistrationService couponRegistrationService;
    private final CouponQueryService couponQueryService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<SellerCouponResponse> register(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @Valid @RequestBody RegisterCouponRequest request) {
        String couponId = couponRegistrationService.registerCoupon(sellerId(seller), request);
        return ApiResponse.ok(couponQueryService.getSellerCoupon(sellerId(seller), couponId));
    }

    @GetMapping
    public ApiResponse<SellerCouponPageResponse> list(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(couponQueryService.listSellerCoupons(sellerId(seller), page, size));
    }

    @GetMapping("/{couponId}")
    public ApiResponse<SellerCouponResponse> get(
            @AuthenticationPrincipal AuthenticatedUser seller, @PathVariable String couponId) {
        return ApiResponse.ok(couponQueryService.getSellerCoupon(sellerId(seller), couponId));
    }

    private static UUID sellerId(AuthenticatedUser seller) {
        return UUID.fromString(seller.memberId());
    }
}
