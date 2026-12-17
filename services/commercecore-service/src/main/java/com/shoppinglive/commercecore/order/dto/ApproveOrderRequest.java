package com.shoppinglive.commercecore.order.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ApproveOrderRequest(
        @NotBlank @Size(max = 200) String paymentKey, @NotBlank @Size(max = 64) String pgOrderId) {}
