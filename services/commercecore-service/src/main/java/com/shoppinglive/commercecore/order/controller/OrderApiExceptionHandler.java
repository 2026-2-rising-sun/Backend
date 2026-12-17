package com.shoppinglive.commercecore.order.controller;

import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.client.catalog.CatalogRequestFailedException;
import com.shoppinglive.commercecore.coupon.exception.InvalidCouponException;
import com.shoppinglive.commercecore.order.client.payment.PaymentRequestFailedException;
import com.shoppinglive.commercecore.order.exception.CartQuantityChangedException;
import com.shoppinglive.commercecore.order.exception.InvalidOrderException;
import com.shoppinglive.commercecore.order.exception.OrderAmountChangedException;
import com.shoppinglive.commercecore.order.exception.OrderNotEditableException;
import com.shoppinglive.commercecore.order.exception.OrderNotFoundException;
import com.shoppinglive.commercecore.order.exception.ProductNotOrderableException;
import com.shoppinglive.commercecore.refund.controller.RefundController;
import com.shoppinglive.commercecore.refund.exception.InvalidRefundException;
import com.shoppinglive.commercecore.refund.exception.RefundConflictException;
import com.shoppinglive.commercecore.sku.exception.InsufficientSkuStockException;
import com.shoppinglive.commercecore.sku.exception.SkuNotFoundException;
import com.shoppinglive.commercecore.sku.exception.SkuSaleEndedException;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.web.CorrelationId;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 고객이 해야 할 행동이 다른 실패는 오류 코드를 나눈다. 예외 메시지에는 내부 ID가 있어 응답에 그대로 쓰지 않는다. */
@Order(0)
@RestControllerAdvice(assignableTypes = {OrderController.class, RefundController.class})
@Slf4j
class OrderApiExceptionHandler {
    private static final int CONFLICT = ErrorCode.CONFLICT.status();

    @ExceptionHandler(OrderNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> orderNotFound(OrderNotFoundException exception) {
        return error(ErrorCode.NOT_FOUND, "주문을 찾을 수 없습니다.", exception);
    }

    /** ArithmeticException은 단가와 수량을 곱한 금액이 저장할 수 있는 범위를 넘을 때 나온다. */
    @ExceptionHandler({
        InvalidOrderException.class,
        SkuNotFoundException.class,
        ArithmeticException.class
    })
    ResponseEntity<ApiResponse<Void>> invalidOrder(RuntimeException exception) {
        return error(ErrorCode.INVALID_REQUEST, "주문할 상품과 수량을 확인해 주세요.", exception);
    }

    @ExceptionHandler(InvalidRefundException.class)
    ResponseEntity<ApiResponse<Void>> invalidRefund(InvalidRefundException exception) {
        return error(ErrorCode.INVALID_REQUEST, "환불할 상품과 수량을 확인해 주세요.", exception);
    }

    @ExceptionHandler(OrderAmountChangedException.class)
    ResponseEntity<ApiResponse<Void>> amountChanged(OrderAmountChangedException exception) {
        return conflict("AMOUNT_CHANGED", "결제 금액이 변경되었습니다. 바뀐 금액을 확인해 주세요.", exception);
    }

    @ExceptionHandler(InsufficientSkuStockException.class)
    ResponseEntity<ApiResponse<Void>> outOfStock(InsufficientSkuStockException exception) {
        return conflict("OUT_OF_STOCK", "재고가 부족합니다. 수량을 확인해 주세요.", exception);
    }

    @ExceptionHandler({ProductNotOrderableException.class, SkuSaleEndedException.class})
    ResponseEntity<ApiResponse<Void>> productNotOrderable(RuntimeException exception) {
        return conflict("PRODUCT_NOT_ORDERABLE", "지금 주문할 수 없는 상품이 있습니다.", exception);
    }

    @ExceptionHandler(InvalidCouponException.class)
    ResponseEntity<ApiResponse<Void>> couponUnavailable(InvalidCouponException exception) {
        return conflict("COUPON_UNAVAILABLE", "사용할 수 없는 쿠폰입니다. 쿠폰을 다시 선택해 주세요.", exception);
    }

    @ExceptionHandler(OrderNotEditableException.class)
    ResponseEntity<ApiResponse<Void>> orderNotEditable(OrderNotEditableException exception) {
        return conflict("ORDER_NOT_EDITABLE", "지금은 바꿀 수 없는 주문입니다. 주문 상태를 확인해 주세요.", exception);
    }

    @ExceptionHandler(RefundConflictException.class)
    ResponseEntity<ApiResponse<Void>> refundNotAllowed(RefundConflictException exception) {
        return conflict("REFUND_NOT_ALLOWED", "환불할 수 없습니다. 환불 기간과 수량을 확인해 주세요.", exception);
    }

    @ExceptionHandler({CartItemNotFoundException.class, CartQuantityChangedException.class})
    ResponseEntity<ApiResponse<Void>> cartChanged(RuntimeException exception) {
        return error(ErrorCode.CONFLICT, "장바구니가 변경되었습니다. 다시 확인해 주세요.", exception);
    }

    @ExceptionHandler({CatalogRequestFailedException.class, PaymentRequestFailedException.class})
    ResponseEntity<ApiResponse<Void>> serviceUnavailable(RuntimeException exception) {
        // 다른 서비스의 장애이므로 원인을 찾을 수 있게 스택까지 남긴다.
        log.warn("외부 서비스 호출 실패", exception);
        return error(ErrorCode.SERVICE_UNAVAILABLE, "잠시 후 다시 시도해 주세요.", exception);
    }

    private ResponseEntity<ApiResponse<Void>> conflict(
            String code, String message, RuntimeException exception) {
        return error(CONFLICT, code, message, exception);
    }

    private ResponseEntity<ApiResponse<Void>> error(
            ErrorCode code, String message, RuntimeException exception) {
        return error(code.status(), code.name(), message, exception);
    }

    private ResponseEntity<ApiResponse<Void>> error(
            int status, String code, String message, RuntimeException exception) {
        log.info("주문 요청 거절. 코드={}, 사유={}", code, exception.getMessage());
        return ResponseEntity.status(status)
                .body(
                        new ApiResponse<>(
                                false,
                                null,
                                new ApiResponse.ApiError(code, message, CorrelationId.current())));
    }
}
