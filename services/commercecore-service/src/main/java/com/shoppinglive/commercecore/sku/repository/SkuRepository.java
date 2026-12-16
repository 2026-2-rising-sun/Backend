package com.shoppinglive.commercecore.sku.repository;

import com.shoppinglive.commercecore.sku.entity.Sku;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SkuRepository extends JpaRepository<Sku, Long> {
    @Query("select s.productId from Sku s where s.skuId = :skuId")
    Optional<Long> findProductId(@Param("skuId") long skuId);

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
