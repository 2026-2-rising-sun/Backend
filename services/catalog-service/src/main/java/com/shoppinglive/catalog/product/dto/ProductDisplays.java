package com.shoppinglive.catalog.product.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Core가 주문과 장바구니에 상품 이름과 사진을 보여줄 때 쓰는 요청과 응답. */
public final class ProductDisplays {
    private ProductDisplays() {}

    public record Request(
            @NotNull(message = "items는 필수입니다.")
                    @Size(max = 100, message = "한 번에 최대 100개까지 조회할 수 있습니다.")
                    List<@NotNull(message = "조회 항목은 필수입니다.") @Valid Item> items) {}

    public record Item(
            @NotNull(message = "skuId는 필수입니다.") @Positive(message = "skuId는 양수여야 합니다.") Long skuId,
            @NotNull(message = "productId는 필수입니다.") @Positive(message = "productId는 양수여야 합니다.")
                    Long productId,
            @NotNull(message = "version은 필수입니다.") @Positive(message = "version은 1 이상이어야 합니다.")
                    Integer version) {}

    public record CurrentRequest(
            @NotEmpty(message = "skuIds는 하나 이상 필요합니다.")
                    @Size(max = 100, message = "한 번에 최대 100개까지 조회할 수 있습니다.")
                    List<
                                    @NotNull(message = "skuId는 필수입니다.")
                                    @Positive(message = "skuId는 양수여야 합니다.") Long>
                            skuIds) {}

    /** 없는 버전과 상품에 속하지 않는 SKU는 items에 넣지 않는다. */
    public record Response(List<Display> items) {}

    /**
     * name과 imageUrl은 version의 값이고 options는 현재 표기다. 같은 SKU의 여러 버전은 version으로 구분한다.
     *
     * @param orderable 상품이 지금 새 주문을 받을 수 있는지. 어느 버전을 조회해도 같다
     * @param brandName 상품의 현재 브랜드명. 없으면 null
     * @param originalPrice 상품의 현재 정가. 없으면 null
     */
    public record Display(
            long skuId,
            int version,
            String name,
            String imageUrl,
            boolean orderable,
            String brandName,
            Long originalPrice,
            List<SkuOption> options) {}
}
