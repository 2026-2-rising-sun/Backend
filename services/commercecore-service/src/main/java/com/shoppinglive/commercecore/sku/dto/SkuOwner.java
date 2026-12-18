package com.shoppinglive.commercecore.sku.dto;

import java.util.UUID;

public record SkuOwner(long skuId, long productId, UUID sellerId) {}
