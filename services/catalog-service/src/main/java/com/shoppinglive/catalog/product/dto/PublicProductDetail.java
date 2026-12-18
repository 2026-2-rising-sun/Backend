package com.shoppinglive.catalog.product.dto;

import com.shoppinglive.catalog.client.commercecore.SalesDisplayStatus;
import com.shoppinglive.catalog.client.commercecore.SalesInfo;
import com.shoppinglive.catalog.product.entity.DeliveryType;
import com.shoppinglive.catalog.product.entity.ManagedProduct;
import com.shoppinglive.catalog.product.entity.Product;
import com.shoppinglive.catalog.product.entity.ProductCategory;
import java.util.List;

/**
 * 공개 상세에 보여줄 상품 기본정보 + 판매정보 스냅샷. 공개 노출 대상(판매중·품절)만 만들어진다.
 *
 * <p>품절·수량은 지연된 표시 정보다. 공개 판매 상태이면 주문 화면 진입을 허용하고 Core에서 최신 재고를 검증한다.
 *
 * @param version Catalog가 관리하는 상품의 현재 버전. 이전 Core 사본이면 null
 * @param skus Catalog가 관리하는 상품의 SKU. 이전 Core 사본이면 빈 목록
 */
public record PublicProductDetail(
        long productId,
        Integer version,
        String name,
        String description,
        String mainImageUrl,
        long price,
        SalesDisplayStatus salesStatus,
        int available,
        boolean saleEnabled,
        ProductCategory category,
        String brandName,
        Long originalPrice,
        Boolean freeShipping,
        DeliveryType deliveryType,
        List<SellerProductResponse.Sku> skus) {

    /** 이전 Core 사본의 버전은 표시 이력의 버전과 뜻이 달라 싣지 않는다. */
    public static PublicProductDetail of(
            Product product, SalesInfo sales, SalesDisplayStatus status) {
        return new PublicProductDetail(
                product.getId(),
                null,
                product.getName(),
                product.getDescription(),
                product.getMainImageUrl(),
                sales.price(),
                status,
                sales.available(),
                product.isSaleEnabled(),
                product.getCategory(),
                null,
                product.getOriginalPrice(),
                product.getFreeShipping(),
                product.getDeliveryType(),
                List.of());
    }

    /** 대표 가격은 공개 목록과 같은 규칙이다. 재고가 있는 SKU의 최저가이고, 모두 품절이면 전체 SKU의 최저가다. */
    public static PublicProductDetail of(
            ManagedProduct product, String mainImageUrl, List<SellerProductResponse.Sku> skus) {
        boolean soldOut = skus.stream().allMatch(sku -> sku.available() == 0);
        long price =
                skus.stream()
                        .filter(sku -> soldOut || sku.available() > 0)
                        .mapToLong(SellerProductResponse.Sku::price)
                        .min()
                        .orElseThrow();
        long available = skus.stream().mapToLong(SellerProductResponse.Sku::available).sum();
        return new PublicProductDetail(
                product.productId(),
                product.version(),
                product.name(),
                product.description(),
                mainImageUrl,
                price,
                product.status().displayStatus(),
                (int) Math.min(available, Integer.MAX_VALUE),
                true,
                product.category(),
                product.brandName(),
                product.originalPrice(),
                null,
                product.deliveryType(),
                skus);
    }

    public boolean purchasable() {
        return saleEnabled && salesStatus.isPubliclyVisible();
    }

    /** 수량 입력 형식의 상한. 실제 재고 상한은 Core 주문 생성에서 검증한다. */
    public int maxQuantity() {
        return purchasable() ? 999999999 : 0;
    }
}
