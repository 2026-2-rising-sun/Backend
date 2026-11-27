package com.shoppinglive.commercecore.sku.event;

import com.shoppinglive.commercecore.product.event.ProductInfoEventPublisher;
import com.shoppinglive.commercecore.product.repository.ProductRepository;
import com.shoppinglive.commercecore.sku.entity.Sku;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 운영자가 범위를 나눠 실행한다. 삭제 행도 재적재하며 기존 revision을 바꾸지 않는다. */
@Service
public class CatalogSnapshotBackfill {
    private final EntityManager entities;
    private final ProductRepository products;
    private final ProductInfoEventPublisher productEvents;
    private final CatalogSnapshotPublisher skuEvents;

    public CatalogSnapshotBackfill(
            EntityManager entities,
            ProductRepository products,
            ProductInfoEventPublisher productEvents,
            CatalogSnapshotPublisher skuEvents) {
        this.entities = entities;
        this.products = products;
        this.productEvents = productEvents;
        this.skuEvents = skuEvents;
    }

    @Transactional
    public void publishProduct(long productId) {
        var product = products.findById(productId).orElseThrow();
        entities.refresh(product, LockModeType.PESSIMISTIC_READ);
        productEvents.publish(product);
        var skus =
                entities.createQuery(
                                "from Sku s where s.productId = :productId order by s.skuId",
                                Sku.class)
                        .setParameter("productId", productId)
                        .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                        .getResultList();
        for (Sku sku : skus) {
            skuEvents.publishMetadata(sku.getSkuId());
            skuEvents.publishInventory(sku.getSkuId());
        }
    }
}
