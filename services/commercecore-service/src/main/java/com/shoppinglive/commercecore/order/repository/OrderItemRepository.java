package com.shoppinglive.commercecore.order.repository;

import com.shoppinglive.commercecore.order.entity.OrderItem;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {
    List<OrderItem> findByOrderIdOrderBySkuId(long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<OrderItem> findLockedById(long id);

    @Query(
            value =
                    """
            select i.* from order_item i join orders o on o.id=i.order_id
            where o.member_id=:member and o.order_number=:orderNumber and o.status='PAID'
            and i.id in (:ids) order by i.id for update of i
            """,
            nativeQuery = true)
    List<OrderItem> lockPaidOrderItems(
            @Param("member") String memberId,
            @Param("orderNumber") String orderNumber,
            @Param("ids") List<Long> ids);
}
