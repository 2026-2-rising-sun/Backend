package com.shoppinglive.commercecore.refund.repository;

import com.shoppinglive.commercecore.refund.entity.*;
import java.util.List;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface RefundItemRepository extends JpaRepository<RefundItem, RefundItemId> {
    List<RefundItem> findByIdRefundRequestIdOrderByIdOrderItemIdAsc(long refundRequestId);

    interface Totals {
        long getQuantity();

        long getAmount();
    }

    @Query(
            value =
                    """
                    SELECT coalesce(sum(i.quantity), 0) AS quantity, coalesce(sum(i.refund_amount), 0) AS amount
                    FROM refund_item i JOIN refund_request r ON r.id = i.refund_request_id
                    WHERE i.order_item_id = :id AND r.status IN ('PENDING', 'UNKNOWN', 'SUCCEEDED')
                    """,
            nativeQuery = true)
    Totals heldOrSucceeded(@Param("id") long orderItemId);

    @Query(
            value =
                    """
                    SELECT coalesce(sum(i.quantity), 0) FROM refund_item i
                    JOIN refund_request r ON r.id = i.refund_request_id
                    WHERE i.order_item_id = :id AND r.status = 'SUCCEEDED'
                    """,
            nativeQuery = true)
    long succeededQuantity(@Param("id") long orderItemId);
}
