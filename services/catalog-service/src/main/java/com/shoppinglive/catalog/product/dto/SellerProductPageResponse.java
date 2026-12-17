package com.shoppinglive.catalog.product.dto;

import java.util.List;

public record SellerProductPageResponse(
        List<SellerProductResponse> items, int page, int size, long totalElements) {}
