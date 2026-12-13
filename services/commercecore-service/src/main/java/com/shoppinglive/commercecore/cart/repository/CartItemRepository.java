package com.shoppinglive.commercecore.cart.repository;

import com.shoppinglive.commercecore.cart.dto.CartItemView;
import com.shoppinglive.commercecore.cart.entity.CartItem;
import com.shoppinglive.commercecore.cart.entity.CartItemKey;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CartItemRepository extends JpaRepository<CartItem, CartItemKey> {
    @Modifying
    @Query(
            value =
                    """
            INSERT INTO cart_item (member_id, sku_id, quantity, created_at, updated_at)
            VALUES (:#{#item.memberId.toString()}, :#{#item.skuId}, :#{#item.quantity},
                    :#{#item.createdAt}, :#{#item.updatedAt})
            ON CONFLICT (member_id, sku_id) DO NOTHING
            """,
            nativeQuery = true)
    int insertIfAbsent(@Param("item") CartItem item);

    @Query(
            """
            SELECT new com.shoppinglive.commercecore.cart.dto.CartItemView(item.skuId, item.quantity)
            FROM CartItem item WHERE item.memberId = :memberId
            ORDER BY item.createdAt DESC, item.skuId
            """)
    List<CartItemView> findOwnedItems(UUID memberId);

    @Modifying(flushAutomatically = true)
    @Query(
            """
            UPDATE CartItem item SET item.quantity = :quantity, item.updatedAt = :updatedAt
            WHERE item.memberId = :memberId AND item.skuId = :skuId
            """)
    int updateQuantity(UUID memberId, long skuId, int quantity, Instant updatedAt);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM CartItem item WHERE item.memberId = :memberId AND item.skuId IN :skuIds")
    int deleteOwnedItems(UUID memberId, List<Long> skuIds);
}
