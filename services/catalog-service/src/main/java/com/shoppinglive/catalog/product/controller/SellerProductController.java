package com.shoppinglive.catalog.product.controller;

import com.shoppinglive.catalog.product.dto.RegisterProductRequest;
import com.shoppinglive.catalog.product.dto.SellerProductResponse;
import com.shoppinglive.catalog.product.dto.UpdateProductRequest;
import com.shoppinglive.catalog.product.service.ProductEditService;
import com.shoppinglive.catalog.product.service.ProductEditService.UploadedImage;
import com.shoppinglive.catalog.product.service.ProductRegistrationService;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 판매자가 Catalog에 상품을 등록·수정·삭제한다. */
@RestController
@RequestMapping("/v1/seller/products")
public class SellerProductController {
    private final ProductRegistrationService registration;
    private final ProductEditService edit;

    public SellerProductController(
            ProductRegistrationService registration, ProductEditService edit) {
        this.registration = registration;
        this.edit = edit;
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
}
