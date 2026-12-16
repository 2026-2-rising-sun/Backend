package com.shoppinglive.catalog.product.service;

import com.shoppinglive.catalog.image.ProductImageStorage;
import com.shoppinglive.catalog.product.dto.SellerProductPageResponse;
import com.shoppinglive.catalog.product.dto.SellerProductResponse;
import com.shoppinglive.catalog.product.entity.ManagedProduct;
import com.shoppinglive.catalog.product.repository.ManagedProductRepository;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class SellerProductQueryService {
    private final ManagedProductRepository products;
    private final ProductImageStorage images;

    public SellerProductQueryService(
            ManagedProductRepository products, ProductImageStorage images) {
        this.products = products;
        this.images = images;
    }

    /** 본인이 Catalog에 등록한 상품만 조회한다. 이전 Core 상품은 여기서 수정하거나 삭제할 수 없어 포함하지 않는다. */
    public SellerProductPageResponse list(String sellerId, int page, int size) {
        List<ManagedProduct> found = products.findBySeller(sellerId, size, (long) page * size);
        Map<Long, List<SellerProductResponse.Sku>> skus =
                products.findSkus(found.stream().map(ManagedProduct::productId).toList());
        return new SellerProductPageResponse(
                found.stream()
                        .map(
                                product ->
                                        SellerProductResponse.of(
                                                product,
                                                images.urlOf(product.imageKey()),
                                                skus.getOrDefault(product.productId(), List.of())))
                        .toList(),
                page,
                size,
                products.countBySeller(sellerId));
    }
}
