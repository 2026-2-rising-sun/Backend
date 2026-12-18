package com.shoppinglive.commercecore.refund.repository;

import com.shoppinglive.commercecore.refund.entity.*;
import java.util.List;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface RefundItemRepository extends JpaRepository<RefundItem, RefundItemId> {
    List<RefundItem> findByIdRefundRequestIdOrderByIdOrderItemIdAsc(long refundRequestId);

    List<RefundItem> findByIdOrderItemIdInOrderByIdOrderItemIdAsc(List<Long> orderItemIds);

    interface ItemQuantities {
        long getOrderItemId();

        long getRefunded();

        /** 성공한 수량과 처리 중인 수량의 합 */
        long getRefundedOrPending();
    }

    /** 환불을 신청한 적이 없거나 모두 실패한 품목은 결과에서 빠진다. */
    @Query(
            """
            select item.id.orderItemId as orderItemId,
                   sum(case when request.status = SUCCEEDED then item.quantity else 0 end) as refunded,
                   sum(item.quantity) as refundedOrPending
            from RefundItem item join RefundRequest request on request.id = item.id.refundRequestId
            where item.id.orderItemId in :orderItemIds and request.status in (SUCCEEDED, PENDING)
            group by item.id.orderItemId
            """)
    List<ItemQuantities> sumQuantities(List<Long> orderItemIds);

    interface Totals {
        long getQuantity();

        long getAmount();
    }

    @Query(
            value =
                    """
                    SELECT coalesce(sum(i.quantity), 0) AS quantity, coalesce(sum(i.refund_amount), 0) AS amount
                    FROM refund_item i JOIN refund_request r ON r.id = i.refund_request_id
                    WHERE i.order_item_id = :id AND r.status IN ('PENDING', 'SUCCEEDED')
                    """,
            nativeQuery = true)
    Totals heldOrSucceeded(@Param("id") long orderItemId);

    /** 같은 주문에서 그 판매자의 배송비가 이미 환불(진행 중 포함)된 금액이다. */
    @Query(
            value =
                    """
                    SELECT coalesce(sum(i.shipping_amount), 0)
                    FROM refund_item i
                    JOIN refund_request r ON r.id = i.refund_request_id
                    JOIN order_item oi ON oi.id = i.order_item_id
                    JOIN sku s ON s.sku_id = oi.sku_id
                    WHERE oi.order_id = :orderId AND s.seller_id = :sellerId
                      AND r.status IN ('PENDING', 'SUCCEEDED')
                    """,
            nativeQuery = true)
    long shippingRefunded(@Param("orderId") long orderId, @Param("sellerId") String sellerId);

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
