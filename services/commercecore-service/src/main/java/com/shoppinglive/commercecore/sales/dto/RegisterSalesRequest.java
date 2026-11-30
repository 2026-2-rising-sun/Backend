package com.shoppinglive.commercecore.sales.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * 판매를 준비할 상품의 가격과 초기 가용 재고를 등록한다.
 *
 * @param productId CommerceCore에 등록된 상품 ID. 등록 시 상품 소유자를 확인한다.
 * @param price 원 단위 판매가
 * @param initialStock 초기 가용 재고. 0으로 시작할 수 있다.
 */
public record RegisterSalesRequest(
        @NotNull(message = "필수 값입니다.") Long productId,
        @NotNull(message = "필수 값입니다.") @Positive(message = "0보다 커야 합니다.") Long price,
        @NotNull(message = "필수 값입니다.") @PositiveOrZero(message = "0 이상이어야 합니다.")
                Integer initialStock) {}
