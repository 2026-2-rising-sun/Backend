package com.shoppinglive.commercecore.sku.dto;

public record SellerSkuView(
        long skuId, long productId, long price, int available, int reserved, boolean saleEnded) {}
