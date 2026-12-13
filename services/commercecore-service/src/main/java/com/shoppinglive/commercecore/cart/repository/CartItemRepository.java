package com.shoppinglive.commercecore.cart.repository;

import com.shoppinglive.commercecore.cart.entity.CartItem;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CartItemRepository extends JpaRepository<CartItem, Long> {
    List<CartItem> findByMemberIdOrderByIdDesc(String memberId);
}
