package com.shoppinglive.commercecore.order.entity;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.*;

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
    private Long id;

    private long orderId;
    private long skuId;
    private int productVersion;
    private int quantity;
    private long unitPrice;
    private long discountAmount;
    private String memberCouponId;

    @Enumerated(EnumType.STRING)
    private Status status;

    private Instant createdAt;
    private Instant updatedAt;

    public static OrderItem create(
            long orderId, long skuId, int version, int quantity, long price, Instant now) {
        if (quantity <= 0 || price < 0 || version <= 0) {
            throw new IllegalArgumentException("주문 품목의 버전·가격·수량이 올바르지 않습니다.");
        }
        OrderItem item = new OrderItem();
        item.orderId = orderId;
        item.skuId = skuId;
        item.productVersion = version;
        item.quantity = quantity;
        item.unitPrice = price;
        item.createdAt = item.updatedAt = now;
        item.status = Status.PENDING;
        return item;
    }

    public long grossAmount() {
        return Math.multiplyExact(unitPrice, quantity);
    }

    public void applyCoupon(String couponId, long discount) {
        if (status != Status.PENDING
                || memberCouponId != null
                || couponId == null
                || discount < 0
                || discount > grossAmount()) {
            throw new IllegalArgumentException("주문 품목에 적용할 수 없는 할인입니다.");
        }
        memberCouponId = couponId;
        discountAmount = discount;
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
