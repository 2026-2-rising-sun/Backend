package com.shoppinglive.commercecore.sku.repository;

import com.shoppinglive.commercecore.sku.dto.SkuOwner;
import com.shoppinglive.commercecore.sku.entity.Sku;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SkuRepository extends JpaRepository<Sku, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Sku> findLockedBySkuId(final long skuId);

    @Query(
            value =
                    """
            SELECT * FROM sku
            WHERE inventory_dirty
            ORDER BY updated_at, sku_id
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """,
            nativeQuery = true)
    List<Sku> findInventoryChangesForUpdate(@Param("batchSize") final int batchSize);

    @Query(
            """
            select s.skuId from Sku s
            where s.restockPending = true and s.skuId > :lastSkuId
            order by s.skuId
            """)
    List<Long> findRestockPendingIds(@Param("lastSkuId") final long lastSkuId, final Limit limit);

    @Query(
            """
            select new com.shoppinglive.commercecore.sku.dto.SkuOwner(s.skuId, s.productId, s.sellerId)
            from Sku s where s.skuId in :skuIds
            """)
    List<SkuOwner> findOwners(@Param("skuIds") final List<Long> skuIds);

    @Modifying
    @Query(
            value =
                    """
            INSERT INTO sku (sku_id, product_id, seller_id, price, available, reserved,
                             is_sale_ended, created_at, updated_at)
            VALUES (:#{#sku.skuId}, :#{#sku.productId}, :#{#sku.sellerId.toString()}, :#{#sku.price},
                    :#{#sku.available}, :#{#sku.reserved}, :#{#sku.saleEnded}, :#{#sku.createdAt}, :#{#sku.updatedAt})
            ON CONFLICT (sku_id) DO NOTHING
            """,
            nativeQuery = true)
    int insertIfAbsent(@Param("sku") final Sku sku);
}
