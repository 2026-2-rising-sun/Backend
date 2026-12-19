package com.shoppinglive.commercecore.coupon.controller;

import com.shoppinglive.commercecore.coupon.exception.CouponClaimBusyException;
import com.shoppinglive.commercecore.coupon.exception.CouponNotClaimableException;
import com.shoppinglive.commercecore.coupon.exception.CouponNotFoundException;
import com.shoppinglive.commercecore.coupon.exception.CouponOwnershipException;
import com.shoppinglive.commercecore.coupon.exception.InvalidCouponException;
import com.shoppinglive.commercecore.sku.exception.SkuNotFoundException;
import com.shoppinglive.commercecore.sku.exception.SkuOwnershipConflictException;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.web.CorrelationId;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(0)
@RestControllerAdvice(
        assignableTypes = {
            MemberCouponController.class,
            SellerCouponController.class,
            InternalCouponSnapshotController.class
        })
class CouponApiExceptionHandler {
    @ExceptionHandler(CouponNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> couponNotFound() {
        return error(ErrorCode.NOT_FOUND, "쿠폰을 찾을 수 없습니다.");
    }

    @ExceptionHandler(CouponOwnershipException.class)
    ResponseEntity<ApiResponse<Void>> notOwnedCoupon() {
        return error(ErrorCode.FORBIDDEN, "본인이 만든 쿠폰만 조회할 수 있습니다.");
    }

    @ExceptionHandler(CouponNotClaimableException.class)
    ResponseEntity<ApiResponse<Void>> notClaimable(CouponNotClaimableException exception) {
        return error(ErrorCode.CONFLICT.status(), "COUPON_NOT_CLAIMABLE", exception.getMessage());
    }

    @ExceptionHandler(CouponClaimBusyException.class)
    ResponseEntity<ApiResponse<Void>> claimBusy(CouponClaimBusyException exception) {
        // 발급하지 않았으므로 1초 뒤 같은 요청을 다시 보내도 된다.
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(failure("COUPON_CLAIM_BUSY", exception.getMessage()));
    }

    @ExceptionHandler(InvalidCouponException.class)
    ResponseEntity<ApiResponse<Void>> invalidCoupon(InvalidCouponException exception) {
        return error(ErrorCode.INVALID_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(SkuNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> skuNotFound() {
        return error(ErrorCode.NOT_FOUND, "상품을 찾을 수 없습니다.");
    }

    @ExceptionHandler(SkuOwnershipConflictException.class)
    ResponseEntity<ApiResponse<Void>> notOwnedSku() {
        return error(ErrorCode.FORBIDDEN, "본인이 판매하는 상품에만 쿠폰을 만들 수 있습니다.");
    }

    private static ResponseEntity<ApiResponse<Void>> error(ErrorCode code, String message) {
        return error(code.status(), code.name(), message);
    }

    private static ResponseEntity<ApiResponse<Void>> error(
            int status, String code, String message) {
        return ResponseEntity.status(status).body(failure(code, message));
    }

    private static ApiResponse<Void> failure(String code, String message) {
        return new ApiResponse<>(
                false, null, new ApiResponse.ApiError(code, message, CorrelationId.current()));
    }
}
