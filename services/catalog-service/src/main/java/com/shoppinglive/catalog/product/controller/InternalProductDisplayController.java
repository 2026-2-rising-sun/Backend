package com.shoppinglive.catalog.product.controller;

import com.shoppinglive.catalog.image.ProductImageStorage;
import com.shoppinglive.catalog.product.dto.ProductDisplays;
import com.shoppinglive.catalog.product.repository.ManagedProductRepository;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Core가 주문 품목의 상품 버전을 확인하고 당시 이름과 사진을 조회한다. 숨기거나 삭제한 상품도 이력이 있으면 반환한다. */
@RestController
public class InternalProductDisplayController {
    private final ManagedProductRepository products;
    private final ProductImageStorage images;

    public InternalProductDisplayController(
            ManagedProductRepository products, ProductImageStorage images) {
        this.products = products;
        this.images = images;
    }

    @PostMapping("/v1/internal/product-displays")
    public ApiResponse<ProductDisplays.Response> find(
            @Valid @RequestBody ProductDisplays.Request request) {
        // 응답은 SKU와 버전으로 구분한다. 같은 항목이 두 번 오면 잘못된 요청이다.
        record SkuVersion(long skuId, int version) {}
        long distinctItems =
                request.items().stream()
                        .map(item -> new SkuVersion(item.skuId(), item.version()))
                        .distinct()
                        .count();
        if (distinctItems != request.items().size()) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST, "skuId와 version이 같은 항목을 두 번 조회할 수 없습니다.");
        }
        return ApiResponse.ok(
                new ProductDisplays.Response(
                        products.findDisplays(request.items()).stream()
                                .map(
                                        row ->
                                                new ProductDisplays.Display(
                                                        row.skuId(),
                                                        row.version(),
                                                        row.name(),
                                                        images.urlOf(row.imageKey()),
                                                        row.orderable(),
                                                        row.options()))
                                .toList()));
    }
}
