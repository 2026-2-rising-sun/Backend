package com.shoppinglive.commercecore.payment.entity;

import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderStatus;
import jakarta.persistence.*;
import java.io.Serializable;
import java.time.Instant;

@Entity
@Table(name = "refund_target_order")
@IdClass(RefundTargetOrder.Key.class)
public class RefundTargetOrder {
    public record Key(long refundRequestId, long orderId) implements Serializable {}

    @Id private long refundRequestId;
    @Id private long orderId;
    private long productIdSnapshot;
    private String sellerIdSnapshot;
    private long refundAmount;
    private Instant createdAt;
    private Integer quantity;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private OrderStatus previousStatus;

    protected RefundTargetOrder() {}

    public RefundTargetOrder(long requestId, Order order, int quantity, long amount, Instant now) {
        refundRequestId = requestId;
        orderId = order.getId();
        productIdSnapshot = order.getProductIdSnapshot();
        sellerIdSnapshot = order.getSellerIdSnapshot();
        refundAmount = amount;
        createdAt = now;
        this.quantity = quantity;
        previousStatus = order.getStatus();
    }
}
