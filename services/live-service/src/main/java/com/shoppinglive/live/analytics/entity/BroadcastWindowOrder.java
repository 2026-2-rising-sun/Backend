package com.shoppinglive.live.analytics.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/** 테이블 정의만 맡는다. 방송 시간 중 결제된 방송 상품 주문이며 재전달 중복은 기본 키와 {@code ON CONFLICT} SQL 로 막는다. */
@Entity
@Table(name = "broadcast_window_order")
@IdClass(BroadcastWindowOrder.Key.class)
public class BroadcastWindowOrder {
    @Id
    @Column(name = "broadcast_id", nullable = false)
    private Long broadcastId;

    @Id
    @Column(name = "order_number", nullable = false, length = 64)
    private String orderNumber;

    @Column(name = "payment_group_number", nullable = false, length = 64)
    private String paymentGroupNumber;

    @Column(name = "member_id", nullable = false, length = 36)
    private String memberId;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "amount", nullable = false)
    private long amount;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Column(name = "paid_at", nullable = false)
    private Instant paidAt;

    protected BroadcastWindowOrder() {}

    public static class Key implements Serializable {
        public Long broadcastId;
        public String orderNumber;

        public Key() {}

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Key key)) {
                return false;
            }
            return Objects.equals(broadcastId, key.broadcastId)
                    && Objects.equals(orderNumber, key.orderNumber);
        }

        @Override
        public int hashCode() {
            return Objects.hash(broadcastId, orderNumber);
        }
    }
}
