package com.shoppinglive.commercecore.order.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** cartOrder가 true이면 결제가 끝났을 때 주문한 SKU를 장바구니에서 지운다. */
public record CreateOrderRequest(
        @NotNull Boolean cartOrder,
        @NotEmpty @Size(max = 100) List<@NotNull @Valid OrderItemRequest> items) {}
