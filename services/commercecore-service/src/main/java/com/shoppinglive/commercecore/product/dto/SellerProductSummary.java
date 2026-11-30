package com.shoppinglive.commercecore.product.dto;

import java.time.Instant;

/**
 * 판매자 상품 목록의 한 항목.
 *
 * @param price SKU가 미등록이면 {@code null}
 * @param available SKU가 미등록이면 {@code null}
 */
public record SellerProductSummary(
        Long productId,
        String name,
        String mainImageUrl,
        Instant createdAt,
        SalesDisplayStatus salesStatus,
        Long price,
        Integer available,
        boolean saleEnabled) {}
