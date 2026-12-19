package com.shoppinglive.commercecore.coupon.controller;

import com.shoppinglive.commercecore.coupon.dto.ClaimableCouponResponse;
import com.shoppinglive.commercecore.coupon.dto.CouponClaimResult;
import com.shoppinglive.commercecore.coupon.dto.MemberCouponResponse;
import com.shoppinglive.commercecore.coupon.service.CouponClaimLock;
import com.shoppinglive.commercecore.coupon.service.CouponQueryService;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.security.AuthenticatedUser;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class MemberCouponController {
    private final CouponClaimLock couponClaimLock;
    private final CouponQueryService couponQueryService;

    @GetMapping("/v1/coupons")
    public ApiResponse<List<ClaimableCouponResponse>> listClaimable(
            @AuthenticationPrincipal AuthenticatedUser member,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(
                couponQueryService.listClaimableCoupons(memberId(member), page, size));
    }

    /** 처음 받으면 201, 이미 받은 쿠폰이면 200으로 기존 쿠폰을 반환한다. 발급 락을 대기 한도 안에 얻지 못하면 503이다. */
    @PostMapping("/v1/coupons/{couponId}/claims")
    public ResponseEntity<ApiResponse<MemberCouponResponse>> claim(
            @AuthenticationPrincipal AuthenticatedUser member, @PathVariable String couponId) {
        CouponClaimResult result = couponClaimLock.claim(memberId(member), couponId);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(
                        ApiResponse.ok(
                                couponQueryService.getMemberCoupon(
                                        memberId(member), result.memberCouponId())));
    }

    @GetMapping("/v1/me/coupons")
    public ApiResponse<List<MemberCouponResponse>> listMine(
            @AuthenticationPrincipal AuthenticatedUser member,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(couponQueryService.listMemberCoupons(memberId(member), page, size));
    }

    private static UUID memberId(AuthenticatedUser member) {
        return UUID.fromString(member.memberId());
    }
}
