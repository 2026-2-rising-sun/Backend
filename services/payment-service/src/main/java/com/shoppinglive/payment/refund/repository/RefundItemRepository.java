package com.shoppinglive.payment.refund.repository;

import com.shoppinglive.payment.refund.entity.RefundItem;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefundItemRepository extends JpaRepository<RefundItem, Long> {
    List<RefundItem> findByRefundId(long refundId);

    /** 0이면 이 환불의 같은 판매자 금액이 이미 있다. */
    @Modifying
    @Query(
            value =
                    """
                    INSERT INTO refund_item (refund_id, seller_id, seller_order_number, amount)
                    VALUES (:refundId, CAST(:sellerId AS VARCHAR(36)),
                            CAST(:sellerOrderNumber AS VARCHAR(64)), :amount)
                    ON CONFLICT DO NOTHING
                    """,
            nativeQuery = true)
    int insertIfAbsent(
            @Param("refundId") long refundId,
            @Param("sellerId") String sellerId,
            @Param("sellerOrderNumber") String sellerOrderNumber,
            @Param("amount") long amount);
}
