package com.shoppinglive.commercecore.order.repository;

import com.shoppinglive.commercecore.order.entity.OrderItem;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {
    List<OrderItem> findByOrderIdOrderBySkuId(long orderId);

    List<OrderItem> findByOrderIdInOrderBySkuId(List<Long> orderIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<OrderItem> findLockedById(long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            """
            select item from OrderItem item
            where item.id in :itemIds
              and exists (
                select 1 from Order o
                where o.id = item.orderId and o.memberId = :memberId
                  and o.orderNumber = :orderNumber and o.status = PAID)
            order by item.id
            """)
    List<OrderItem> lockPaidOrderItems(UUID memberId, String orderNumber, List<Long> itemIds);
}
