package com.shoppinglive.payment.payment.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;

/** sellerOrderNumber와 commissionRate는 이전 요청 형식에만 있다. 없으면 null이다. */
public record SellerAmountRequest(
        @Pattern(regexp = ".*\\S.*", message = "공백일 수 없습니다.") @Size(max = 64)
                String sellerOrderNumber,
        @NotNull UUID sellerId,
        @NotNull @Min(1) Long amount,
        @DecimalMin("0") @DecimalMax("1") @Digits(integer = 1, fraction = 4)
                BigDecimal commissionRate) {}
