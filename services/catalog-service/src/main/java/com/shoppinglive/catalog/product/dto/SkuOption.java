package com.shoppinglive.catalog.product.dto;

import com.shoppinglive.catalog.product.entity.OptionType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** SKU를 구분하는 옵션 하나. 예: COLOR 흰색 */
public record SkuOption(
        @NotNull(message = "옵션 종류는 필수입니다.") OptionType type,
        @NotBlank(message = "옵션 값은 필수입니다.") String value) {}
