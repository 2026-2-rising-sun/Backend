package com.shoppinglive.commercecore.sku.controller;

import com.shoppinglive.commercecore.sku.exception.InvalidSkuInitializationException;
import com.shoppinglive.commercecore.sku.exception.InvalidSkuUpdateException;
import com.shoppinglive.commercecore.sku.exception.SkuNotFoundException;
import com.shoppinglive.commercecore.sku.exception.SkuOwnershipConflictException;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.web.CorrelationId;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(0)
@RestControllerAdvice(assignableTypes = InternalSkuController.class)
public class SkuExceptionHandler {
    @ExceptionHandler({InvalidSkuInitializationException.class, InvalidSkuUpdateException.class})
    public ResponseEntity<ApiResponse<Void>> invalidRequest(final RuntimeException exception) {
        return error(ErrorCode.INVALID_REQUEST, exception);
    }

    @ExceptionHandler(SkuNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> notFound(final SkuNotFoundException exception) {
        return error(ErrorCode.NOT_FOUND, exception);
    }

    @ExceptionHandler(SkuOwnershipConflictException.class)
    public ResponseEntity<ApiResponse<Void>> conflict(
            final SkuOwnershipConflictException exception) {
        return error(ErrorCode.CONFLICT, exception);
    }

    private ResponseEntity<ApiResponse<Void>> error(
            final ErrorCode code, final RuntimeException exception) {
        return ResponseEntity.status(code.status())
                .body(ApiResponse.fail(code, exception.getMessage(), CorrelationId.current()));
    }
}
