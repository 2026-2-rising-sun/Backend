package com.shoppinglive.commercecore.cart.repository;

import com.shoppinglive.commercecore.cart.entity.CartItem;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface CartItemRepository extends JpaRepository<CartItem, Long> {
    List<CartItem> findByMemberIdOrderByIdDesc(String memberId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<CartItem> findLockedByMemberIdAndId(String memberId, long itemId);
}
