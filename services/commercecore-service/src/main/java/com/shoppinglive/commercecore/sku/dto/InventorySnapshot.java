package com.shoppinglive.commercecore.sku.dto;

import java.time.Instant;

public record InventorySnapshot(
        Long skuId,
        Long productId,
        Long inventoryVersion,
        Integer available,
        Integer reserved,
        Instant capturedAt) {}
