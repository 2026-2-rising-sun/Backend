package com.shoppinglive.catalog.product.dto;

import com.shoppinglive.catalog.product.entity.DeliveryType;
import com.shoppinglive.catalog.product.entity.ProductCategory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 이름·설명·브랜드명·옵션 값의 길이와 옵션 조합은 공백을 뺀 뒤 서비스가 검사한다. */
public record RegisterProductRequest(
        @NotNull(message = "상품명은 필수입니다.") String name,
        @NotNull(message = "상품 설명은 필수입니다.") String description,
        ProductCategory category,
        String brandName,
        @PositiveOrZero(message = "정가는 0 이상이어야 합니다.") Long originalPrice,
        DeliveryType deliveryType,
        @NotEmpty(message = "SKU는 하나 이상 필요합니다.") @Size(max = 100, message = "SKU는 최대 100개입니다.")
                List<@NotNull(message = "SKU 항목은 필수입니다.") @Valid InitialSku> skus) {

    public record InitialSku(
            List<@NotNull(message = "옵션 항목은 필수입니다.") @Valid SkuOption> options,
            @NotNull(message = "가격은 필수입니다.") @Positive(message = "가격은 1원 이상이어야 합니다.") Long price,
            @NotNull(message = "초기 재고는 필수입니다.") @PositiveOrZero(message = "초기 재고는 0 이상이어야 합니다.")
                    Integer initialStock) {
        public InitialSku {
            options = options == null ? List.of() : options;
        }
    }
}
