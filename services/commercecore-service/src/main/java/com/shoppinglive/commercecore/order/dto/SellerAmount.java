package com.shoppinglive.commercecore.order.dto;

import java.util.UUID;

public record SellerAmount(UUID sellerId, long amount) {}
