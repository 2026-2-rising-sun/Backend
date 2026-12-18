package com.shoppinglive.catalog.product.entity;

/** Catalog가 직접 관리하는 상품의 현재 값. 이전 Core가 보낸 사본은 {@link Product}로 읽는다. */
public record ManagedProduct(
        long productId,
        String sellerId,
        String name,
        String description,
        String imageKey,
        ProductCategory category,
        String brandName,
        Long originalPrice,
        DeliveryType deliveryType,
        PublicationStatus status,
        int version,
        boolean deleted) {}
