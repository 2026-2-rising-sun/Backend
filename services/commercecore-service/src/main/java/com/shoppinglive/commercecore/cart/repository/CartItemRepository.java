package com.shoppinglive.commercecore.cart.repository;

import com.shoppinglive.commercecore.cart.dto.SelectedCartItem;
import com.shoppinglive.commercecore.cart.entity.CartItem;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CartItemRepository extends JpaRepository<CartItem, Long> {
    List<CartItem> findByMemberIdOrderByIdDesc(String memberId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<CartItem> findLockedByMemberIdAndId(String memberId, long itemId);

    // DB에서 잠근 시점의 희망 수량을 가져오며 영속성 컨텍스트에 남은 엔티티를 재사용하지 않는다.
    @Query(
            value =
                    """
            SELECT id, sku_id, quantity FROM cart_item
            WHERE member_id = :memberId AND id IN (:itemIds)
            ORDER BY id FOR UPDATE
            """,
            nativeQuery = true)
    List<SelectedCartItem> selectOwnedForUpdate(
            @Param("memberId") String memberId, @Param("itemIds") List<Long> itemIds);
}
