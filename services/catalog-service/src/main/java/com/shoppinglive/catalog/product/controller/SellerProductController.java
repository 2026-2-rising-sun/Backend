package com.shoppinglive.catalog.product.controller;

import com.shoppinglive.catalog.product.dto.AdjustSkuStockRequest;
import com.shoppinglive.catalog.product.dto.ChangeSkuPriceRequest;
import com.shoppinglive.catalog.product.dto.RegisterProductRequest;
import com.shoppinglive.catalog.product.dto.SellerProductPageResponse;
import com.shoppinglive.catalog.product.dto.SellerProductResponse;
import com.shoppinglive.catalog.product.dto.UpdateProductRequest;
import com.shoppinglive.catalog.product.service.ProductEditService;
import com.shoppinglive.catalog.product.service.ProductEditService.UploadedImage;
import com.shoppinglive.catalog.product.service.ProductRegistrationService;
import com.shoppinglive.catalog.product.service.SellerProductQueryService;
import com.shoppinglive.catalog.product.service.SellerSkuService;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 판매자가 본인 상품을 등록·조회·수정·삭제하고 SKU의 가격과 재고를 바꾼다. */
@RestController
@RequestMapping("/v1/seller/products")
public class SellerProductController {
    private static final int MAX_PAGE_SIZE = 100;

    private final ProductRegistrationService registration;
    private final ProductEditService edit;
    private final SellerProductQueryService query;
    private final SellerSkuService skus;

    public SellerProductController(
            ProductRegistrationService registration,
            ProductEditService edit,
            SellerProductQueryService query,
            SellerSkuService skus) {
        this.registration = registration;
        this.edit = edit;
        this.query = query;
        this.skus = skus;
    }

    @GetMapping
    public ApiResponse<SellerProductPageResponse> list(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST,
                    "page 는 0 이상, size 는 1~" + MAX_PAGE_SIZE + " 이어야 합니다.");
        }
        return ApiResponse.ok(query.list(seller.memberId(), page, size));
    }

    @PostMapping(path = "/registrations", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<SellerProductResponse>> register(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @RequestHeader(name = "X-Idempotency-Key", required = false) String registrationKey,
            @Valid @RequestPart("request") RegisterProductRequest request,
            @RequestPart("file") MultipartFile file)
            throws IOException {
        if (registrationKey == null || registrationKey.isBlank() || registrationKey.length() > 64) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST, "X-Idempotency-Key(1~64자)가 필요합니다.");
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(
                        ApiResponse.ok(
                                registration.register(
                                        seller.memberId(),
                                        registrationKey,
                                        request,
                                        file.getBytes(),
                                        file.getContentType(),
                                        file.getOriginalFilename())));
    }

    @PatchMapping(path = "/{productId}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<SellerProductResponse> update(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @PathVariable long productId,
            @Valid @RequestPart("request") UpdateProductRequest request,
            @RequestPart(name = "file", required = false) MultipartFile file)
            throws IOException {
        UploadedImage image =
                file == null
                        ? null
                        : new UploadedImage(
                                file.getBytes(), file.getContentType(), file.getOriginalFilename());
        return ApiResponse.ok(edit.update(seller.memberId(), productId, request, image));
    }

    @DeleteMapping("/{productId}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @PathVariable long productId,
            @RequestParam int version) {
        edit.delete(seller.memberId(), productId, version);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{productId}/skus/{skuId}/price")
    public ResponseEntity<Void> changePrice(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @PathVariable long productId,
            @PathVariable long skuId,
            @Valid @RequestBody ChangeSkuPriceRequest request) {
        skus.changePrice(seller.memberId(), productId, skuId, request.price());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{productId}/skus/{skuId}/stock-adjustments")
    public ResponseEntity<Void> adjustStock(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @PathVariable long productId,
            @PathVariable long skuId,
            @Valid @RequestBody AdjustSkuStockRequest request) {
        skus.adjustStock(seller.memberId(), productId, skuId, request.quantityDelta());
        return ResponseEntity.noContent().build();
    }
}
