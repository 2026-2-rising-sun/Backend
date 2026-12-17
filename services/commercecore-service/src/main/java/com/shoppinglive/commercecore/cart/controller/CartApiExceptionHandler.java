package com.shoppinglive.commercecore.cart.controller;

import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.exception.DuplicateCartItemException;
import com.shoppinglive.commercecore.client.catalog.CatalogRequestFailedException;
import com.shoppinglive.commercecore.sku.exception.SkuNotFoundException;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.web.CorrelationId;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(0)
@RestControllerAdvice(assignableTypes = CartController.class)
@Slf4j
class CartApiExceptionHandler {
    @ExceptionHandler(DuplicateCartItemException.class)
    ResponseEntity<ApiResponse<Void>> alreadyInCart() {
        return error(ErrorCode.CONFLICT.status(), "ALREADY_IN_CART", "이미 장바구니에 담은 상품입니다.");
    }

    @ExceptionHandler(CartItemNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> cartItemNotFound() {
        return error(ErrorCode.NOT_FOUND, "장바구니에 없는 상품입니다.");
    }

    @ExceptionHandler(SkuNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> skuNotFound() {
        return error(ErrorCode.NOT_FOUND, "상품을 찾을 수 없습니다.");
    }

    @ExceptionHandler(CatalogRequestFailedException.class)
    ResponseEntity<ApiResponse<Void>> catalogUnavailable(CatalogRequestFailedException exception) {
        log.warn("상품 정보를 조회하지 못해 장바구니를 반환하지 않음", exception);
        return error(ErrorCode.SERVICE_UNAVAILABLE, "잠시 후 다시 시도해 주세요.");
    }

    private static ResponseEntity<ApiResponse<Void>> error(ErrorCode code, String message) {
        return error(code.status(), code.name(), message);
    }

    private static ResponseEntity<ApiResponse<Void>> error(
            int status, String code, String message) {
        return ResponseEntity.status(status)
                .body(
                        new ApiResponse<>(
                                false,
                                null,
                                new ApiResponse.ApiError(code, message, CorrelationId.current())));
    }
}
