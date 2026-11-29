package com.shoppinglive.live.analytics.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 테이블 정의만 맡는다. 재전달 중복은 주문 번호 기본 키와 {@code ON CONFLICT} SQL 로 막는다. */
@Entity
@Table(name = "broadcast_attributed_order")
public class BroadcastAttributedOrder {
    @Id
    @Column(name = "order_number", nullable = false, length = 64)
    private String orderNumber;

    @Column(name = "broadcast_id", nullable = false)
    private Long broadcastId;

    @Column(name = "member_id", nullable = false, length = 36)
    private String memberId;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "amount", nullable = false)
    private long amount;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Column(name = "payment_group_number", length = 64)
    private String paymentGroupNumber;

    @Column(name = "clicked_at", nullable = false)
    private Instant clickedAt;

    @Column(name = "paid_at", nullable = false)
    private Instant paidAt;

    protected BroadcastAttributedOrder() {}
}
