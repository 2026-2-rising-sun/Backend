package com.shoppinglive.commercecore.refund.repository;

import com.shoppinglive.commercecore.order.entity.OrderItem;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface RefundOrderItems extends Repository<OrderItem, Long> {
    /** 품목 PK 순으로 잠그고 주문 헤더는 잠그지 않는다. */
    @Query(
            value =
                    """
                    SELECT i.* FROM order_item i JOIN orders o ON o.id = i.order_id
                    WHERE o.member_id = :member AND o.order_number = :orderRef AND o.status = 'PAID' AND i.id IN (:ids)
                    ORDER BY i.id FOR UPDATE OF i
                    """,
            nativeQuery = true)
    List<OrderItem> lock(
            @Param("member") String member,
            @Param("orderRef") String orderRef,
            @Param("ids") List<Long> ids);
}
