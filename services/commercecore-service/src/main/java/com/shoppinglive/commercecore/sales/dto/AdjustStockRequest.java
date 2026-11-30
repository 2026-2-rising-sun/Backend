package com.shoppinglive.commercecore.sales.dto;

import jakarta.validation.constraints.NotNull;

/** 가용 재고를 조정할 수량. 양수는 추가, 음수는 차감이며 0은 현재 수량을 유지한다. */
public record AdjustStockRequest(@NotNull(message = "필수 값입니다.") Integer delta) {}
