package com.shoppinglive.commercecore.coupon.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public record CouponSettings(
        @NotBlank(message = "비어 있을 수 없습니다.") @Size(max = 100, message = "크기는 {min}~{max} 범위여야 합니다.")
                String name,
        @NotNull(message = "필수 값입니다.") @Positive(message = "0보다 커야 합니다.") Long fixedDiscount,
        @NotNull(message = "필수 값입니다.") Integer issuanceLimit,
        @NotNull(message = "필수 값입니다.") Instant startsAt,
        @NotNull(message = "필수 값입니다.") Instant endsAt,
        @NotNull(message = "필수 값입니다.") Instant expiresAt,
        @NotEmpty(message = "비어 있을 수 없습니다.")
                List<@NotNull(message = "필수 값입니다.") @Positive(message = "0보다 커야 합니다.") Long>
                        productIds) {}
