package com.shoppinglive.commercecore.order.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "order_item")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderItem {
    public enum Status {
        PENDING,
        PAID,
        CANCELLED,
        PARTIALLY_REFUNDED,
        REFUNDED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private long orderId;

    @Column(name = "sku_id", nullable = false, updatable = false)
    private long skuId;

    @Column(name = "product_version", nullable = false, updatable = false)
    private int productVersion;

    @Column(name = "quantity", nullable = false, updatable = false)
    private int quantity;

    @Column(name = "unit_price", nullable = false, updatable = false)
    private long unitPrice;

    @Column(name = "discount_amount", nullable = false)
    private long discountAmount;

    @Column(name = "member_coupon_id", length = 36, unique = true)
    private String memberCouponId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private Status status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public static OrderItem create(
            long orderId,
            long skuId,
            int productVersion,
            int quantity,
            long unitPrice,
            Instant now) {
        if (quantity <= 0 || unitPrice < 0 || productVersion <= 0) {
            throw new IllegalArgumentException("주문 품목의 버전·가격·수량이 올바르지 않습니다.");
        }
        OrderItem item = new OrderItem();
        item.orderId = orderId;
        item.skuId = skuId;
        item.productVersion = productVersion;
        item.quantity = quantity;
        item.unitPrice = unitPrice;
        item.createdAt = item.updatedAt = now;
        item.status = Status.PENDING;
        return item;
    }

    public long grossAmount() {
        return Math.multiplyExact(unitPrice, quantity);
    }

    public void applyCoupon(String memberCouponId, long discountAmount) {
        if (status != Status.PENDING
                || this.memberCouponId != null
                || memberCouponId == null
                || discountAmount < 0
                || discountAmount > grossAmount()) {
            throw new IllegalArgumentException("주문 품목에 적용할 수 없는 할인입니다.");
        }
        this.memberCouponId = memberCouponId;
        this.discountAmount = discountAmount;
    }

    public void markPaid(Instant now) {
        if (status != Status.PENDING) {
            throw new IllegalStateException("결제 대기 품목만 확정할 수 있습니다.");
        }
        status = Status.PAID;
        updatedAt = now;
    }

    public void cancel(Instant now) {
        if (status != Status.PENDING) {
            throw new IllegalStateException("결제 대기 품목만 취소할 수 있습니다.");
        }
        status = Status.CANCELLED;
        memberCouponId = null;
        updatedAt = now;
    }

    public void recordRefund(int successfulQuantity, Instant now) {
        if (status != Status.PAID && status != Status.PARTIALLY_REFUNDED) {
            throw new IllegalStateException("결제한 품목만 환불할 수 있습니다.");
        }
        if (successfulQuantity <= 0 || successfulQuantity > quantity) {
            throw new IllegalArgumentException("누적 환불 수량이 구매 수량 범위를 벗어났습니다.");
        }
        status = successfulQuantity == quantity ? Status.REFUNDED : Status.PARTIALLY_REFUNDED;
        if (status == Status.REFUNDED) {
            memberCouponId = null;
        }
        updatedAt = now;
    }
}
