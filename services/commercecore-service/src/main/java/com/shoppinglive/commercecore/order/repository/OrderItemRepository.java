package com.shoppinglive.commercecore.order.repository;

import com.shoppinglive.commercecore.order.entity.OrderItem;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {
    List<OrderItem> findByOrderIdOrderBySkuId(long orderId);
}
