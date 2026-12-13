package com.shoppinglive.commercecore.cart.entity;

import java.io.Serializable;
import java.util.UUID;

public record CartItemKey(UUID memberId, long skuId) implements Serializable {}
