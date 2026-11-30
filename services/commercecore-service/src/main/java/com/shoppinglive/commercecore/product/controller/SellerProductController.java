package com.shoppinglive.commercecore.product.controller;

import com.shoppinglive.commercecore.product.dto.ChangeProductSaleStateRequest;
import com.shoppinglive.commercecore.product.dto.ProductResponse;
import com.shoppinglive.commercecore.product.dto.RegisterProductRequest;
import com.shoppinglive.commercecore.product.dto.UpdateProductRequest;
import com.shoppinglive.commercecore.product.entity.Product;
import com.shoppinglive.commercecore.product.service.ProductLifecycleService;
import com.shoppinglive.commercecore.product.service.ProductRegistrationService;
import com.shoppinglive.commercecore.product.service.ProductUpdateService;
import com.shoppinglive.commercecore.storage.ImageUrlResolver;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 판매자가 상품 기본정보를 등록·수정하고 상품 전체의 판매 여부와 삭제를 관리한다. */
@RestController
@RequestMapping("/v1/seller/products")
public class SellerProductController {

    static final String IDEMPOTENCY_KEY_HEADER = "X-Idempotency-Key";
    private static final int IDEMPOTENCY_KEY_MAX_LENGTH = 64;

    private final ProductRegistrationService registrationService;
    private final ProductUpdateService updateService;
    private final ImageUrlResolver imageUrlResolver;
    private final ProductLifecycleService lifecycle;

    public SellerProductController(
            ProductRegistrationService registrationService,
            ProductUpdateService updateService,
            ProductLifecycleService lifecycle,
            ImageUrlResolver imageUrlResolver) {
        this.registrationService = registrationService;
        this.updateService = updateService;
        this.imageUrlResolver = imageUrlResolver;
        this.lifecycle = lifecycle;
    }

    /** 같은 판매자가 멱등키를 재사용하면 기존 상품을 201로 반환한다. 새 요청의 기본정보는 상품에 반영하지 않는다. */
    @PostMapping
    public ResponseEntity<ApiResponse<ProductResponse>> register(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @RequestHeader(name = IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody RegisterProductRequest request) {
        // 헤더 누락을 스프링에 맡기면 공통 핸들러가 500 으로 돌려서 직접 검사한다.
        if (!StringUtils.hasText(idempotencyKey)
                || idempotencyKey.length() > IDEMPOTENCY_KEY_MAX_LENGTH) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST,
                    IDEMPOTENCY_KEY_HEADER + " 헤더가 필요합니다 (1~" + IDEMPOTENCY_KEY_MAX_LENGTH + "자).");
        }
        Product product =
                registrationService.register(
                        request.toCommand(), idempotencyKey, seller.memberId());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(toResponse(product)));
    }

    /** 수정 경로의 누락 ID는 SELLER 인가 후 입력 오류로 응답한다. */
    @PatchMapping("/")
    public ApiResponse<Void> missingProductId() {
        throw new BusinessException(ErrorCode.INVALID_REQUEST, "productId 는 필수입니다.");
    }

    /** 기본정보 부분 수정·대표 이미지 교체. 응답의 version 을 다음 수정 요청에 그대로 보내야 한다. */
    @PatchMapping("/{productId}")
    public ApiResponse<ProductResponse> update(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @PathVariable Long productId,
            @Valid @RequestBody UpdateProductRequest request) {
        return ApiResponse.ok(
                toResponse(
                        updateService.update(productId, request.toCommand(), seller.memberId())));
    }

    private ProductResponse toResponse(Product product) {
        return ProductResponse.of(product, imageUrlResolver.urlOf(product.getMainImageId()));
    }

    @PatchMapping("/{productId}/sale-state")
    public ApiResponse<ProductResponse> changeSaleState(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @PathVariable Long productId,
            @Valid @RequestBody ChangeProductSaleStateRequest request) {
        return ApiResponse.ok(
                toResponse(
                        lifecycle.changeSaleState(
                                productId,
                                request.saleEnabled(),
                                request.version(),
                                seller.memberId())));
    }

    @DeleteMapping("/{productId}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @PathVariable Long productId,
            @RequestParam(name = "version") Long version) {
        lifecycle.delete(productId, version, seller.memberId());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/")
    public ApiResponse<Void> missingDeleteProductId() {
        throw new BusinessException(ErrorCode.INVALID_REQUEST, "productId 는 필수입니다.");
    }
}
