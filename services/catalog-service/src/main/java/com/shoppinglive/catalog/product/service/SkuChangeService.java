package com.shoppinglive.catalog.product.service;

import com.shoppinglive.catalog.product.entity.ManagedProduct;
import com.shoppinglive.catalog.product.repository.ManagedProductRepository;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Core에서 바뀐 가격과 재고를 화면과 검색에 반영한다. 모르는 SKU와 삭제한 상품의 변경은 보여줄 곳이 없으므로 넘어간다. */
@Service
public class SkuChangeService {
    private static final Logger log = LoggerFactory.getLogger(SkuChangeService.class);

    private final ManagedProductRepository products;

    public SkuChangeService(ManagedProductRepository products) {
        this.products = products;
    }

    @Transactional
    public void applyPrice(long skuId, long price) {
        lockProduct(skuId)
                .ifPresent(product -> products.updatePrice(product.productId(), skuId, price));
    }

    @Transactional
    public void applyStock(long skuId, int available) {
        lockProduct(skuId)
                .ifPresent(product -> products.updateAvailable(product, skuId, available));
    }

    private Optional<ManagedProduct> lockProduct(long skuId) {
        Optional<Long> productId = products.findProductId(skuId);
        if (productId.isEmpty()) log.warn("Catalog에 없는 SKU의 변경을 넘어감: SKU={}", skuId);
        return productId.flatMap(products::lock).filter(product -> !product.deleted());
    }
}
