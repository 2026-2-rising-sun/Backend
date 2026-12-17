package com.shoppinglive.catalog.product.dto;

import com.shoppinglive.catalog.product.entity.ProductCategory;
import jakarta.validation.constraints.NotNull;

/** 보내지 않은 항목은 그대로 둔다. version은 수정 화면이 마지막으로 읽은 상품 버전이다. */
public record UpdateProductRequest(
        String name,
        String description,
        ProductCategory category,
        @NotNull(message = "version은 필수입니다.") Integer version) {}
