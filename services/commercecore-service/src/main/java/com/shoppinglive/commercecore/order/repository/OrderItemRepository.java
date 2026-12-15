package com.shoppinglive.commercecore.order.repository;

import com.shoppinglive.commercecore.order.entity.OrderItem;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {
    List<OrderItem> findByOrderIdOrderBySkuId(long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<OrderItem> findLockedById(long id);

    @Query(
            value =
                    """
            select item.* from order_item item join orders o on o.id = item.order_id
            where o.member_id = :memberId and o.order_number = :orderNumber and o.status = 'PAID'
            and item.id in (:itemIds) order by item.id for update of item
            """,
            nativeQuery = true)
    List<OrderItem> lockPaidOrderItems(
            @Param("memberId") String memberId,
            @Param("orderNumber") String orderNumber,
            @Param("itemIds") List<Long> itemIds);
}
