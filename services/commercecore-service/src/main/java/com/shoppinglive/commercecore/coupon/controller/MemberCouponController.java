package com.shoppinglive.commercecore.coupon.controller;

import com.shoppinglive.commercecore.coupon.claim.CouponClaimIntake;
import com.shoppinglive.commercecore.coupon.dto.ClaimableCouponResponse;
import com.shoppinglive.commercecore.coupon.dto.CouponClaimAcceptedResponse;
import com.shoppinglive.commercecore.coupon.dto.MemberCouponResponse;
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
    private final CouponClaimIntake couponClaimIntake;
    private final CouponQueryService couponQueryService;

    @GetMapping("/v1/coupons")
    public ApiResponse<List<ClaimableCouponResponse>> listClaimable(
            @AuthenticationPrincipal AuthenticatedUser member,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(
                couponQueryService.listClaimableCoupons(memberId(member), page, size));
    }

    /**
     * 새 신청은 발급을 기다리지 않고 202로 접수만 알린다. 이미 접수했거나 받은 회원이면 200 {@code ALREADY_REQUESTED}다. Redis를 쓸 수
     * 없을 때는 DB로 확인해 이미 받은 쿠폰을 200으로 반환한다.
     */
    @PostMapping("/v1/coupons/{couponId}/claims")
    public ResponseEntity<ApiResponse<?>> claim(
            @AuthenticationPrincipal AuthenticatedUser member, @PathVariable String couponId) {
        CouponClaimIntake.Receipt receipt = couponClaimIntake.accept(memberId(member), couponId);
        return switch (receipt.outcome()) {
            case ACCEPTED ->
                    ResponseEntity.status(HttpStatus.ACCEPTED)
                            .body(
                                    ApiResponse.ok(
                                            CouponClaimAcceptedResponse.accepted(
                                                    receipt.couponId())));
            case ALREADY_REQUESTED ->
                    ResponseEntity.ok(
                            ApiResponse.ok(
                                    CouponClaimAcceptedResponse.alreadyRequested(
                                            receipt.couponId())));
            case ALREADY_ISSUED ->
                    ResponseEntity.ok(
                            ApiResponse.ok(
                                    couponQueryService.getMemberCoupon(
                                            memberId(member), receipt.issuedMemberCouponId())));
        };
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
