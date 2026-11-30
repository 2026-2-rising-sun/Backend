package com.shoppinglive.commercecore.sku.dto;

import com.shoppinglive.commercecore.sku.entity.SkuSaleStatus;
import java.time.Instant;

public record SkuSnapshot(
        Long skuId,
        Long productId,
        Long metadataVersion,
        Long productMetadataVersion,
        Long price,
        String currency,
        String optionLabel,
        String productNameSnapshot,
        SkuSaleStatus saleStatus,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt) {}
