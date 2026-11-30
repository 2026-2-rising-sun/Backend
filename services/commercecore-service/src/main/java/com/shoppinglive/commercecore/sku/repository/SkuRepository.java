package com.shoppinglive.commercecore.sku.repository;

import com.shoppinglive.commercecore.sku.dto.InventorySnapshot;
import com.shoppinglive.commercecore.sku.dto.SkuSnapshot;
import com.shoppinglive.commercecore.sku.dto.SkuView;
import com.shoppinglive.commercecore.sku.entity.Sku;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.hibernate.LockOptions;
import org.hibernate.jpa.SpecHints;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;

public interface SkuRepository extends JpaRepository<Sku, Long> {
    List<SkuView> findBySkuIdInOrderBySkuIdAsc(Collection<Long> skuIds);

    List<SkuView> findByProductIdInOrderByProductIdAscSkuIdAsc(Collection<Long> productIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Sku s where s.skuId in :skuIds order by s.skuId")
    List<Sku> lockInIdOrder(Collection<Long> skuIds);

    @Query(
            """
            select s.skuId, s.productId, column(s.metadata_version as Long), s.metadataProductVersion,
                   s.price, 'KRW', s.optionLabel, s.productNameSnapshot, s.saleStatus, s.createdAt,
                   column(s.metadata_updated_at as Instant), s.deletedAt
            from Sku s where s.skuId = :skuId
            """)
    Optional<SkuSnapshot> metadataSnapshot(long skuId);

    @Query(
            """
            select s.skuId, s.productId, s.inventoryVersion, s.available, s.reserved, s.inventoryChangedAt
            from Sku s where s.skuId = :skuId
            """)
    Optional<InventorySnapshot> inventorySnapshot(long skuId);

    @Modifying
    @Query(
            value =
                    """
            update sku set metadata_product_version = coalesce(
                    (select p.version from product p where p.id = sku.product_id), 0),
                metadata_version = metadata_version + :changes,
                metadata_updated_at = case when :changes > 0 then current_timestamp else metadata_updated_at end
            where id = :skuId
            """,
            nativeQuery = true)
    void captureMetadataRevision(long skuId, long changes);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(
            @QueryHint(
                    name = SpecHints.HINT_SPEC_LOCK_TIMEOUT,
                    value = "" + LockOptions.SKIP_LOCKED))
    @Query(
            """
            select s.skuId from Sku s
            where s.inventoryVersion > column(s.inventory_published_version as Long)
            order by s.skuId
            """)
    List<Long> lockUnpublishedInventory(Limit limit);

    @Modifying
    @Query(
            value =
                    "update sku set inventory_published_version = inventory_version where id = :skuId",
            nativeQuery = true)
    void markInventoryPublished(long skuId);
}
