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

    /** 주문 당시 상품 이름. 저장을 시작하기 전의 주문에는 없다. */
    @Column(name = "product_name", updatable = false, length = 100)
    private String productName;

    /** 주문 당시 옵션 이름. 옵션이 없는 상품에도 없다. */
    @Column(name = "option_name", updatable = false)
    private String optionName;

    @Column(name = "quantity", nullable = false, updatable = false)
    private int quantity;

    @Column(name = "unit_price", nullable = false)
    private long unitPrice;

    @Column(name = "discount_amount", nullable = false)
    private long discountAmount;

    @Column(name = "member_coupon_id", length = 36)
    private String memberCouponId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private Status status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** 금액은 {@link #applyPrice}로 채운다. */
    public static OrderItem create(
            long orderId,
            long skuId,
            int productVersion,
            String productName,
            String optionName,
            int quantity,
            String memberCouponId,
            Instant now) {
        if (quantity <= 0 || productVersion <= 0) {
            throw new IllegalArgumentException("주문 품목의 버전·수량이 올바르지 않습니다.");
        }
        OrderItem item = new OrderItem();
        item.orderId = orderId;
        item.skuId = skuId;
        item.productVersion = productVersion;
        item.productName = productName;
        item.optionName = optionName;
        item.quantity = quantity;
        item.memberCouponId = memberCouponId;
        item.createdAt = item.updatedAt = now;
        item.status = Status.PENDING;
        return item;
    }

    public long grossAmount() {
        return Math.multiplyExact(unitPrice, quantity);
    }

    public long paymentAmount() {
        return grossAmount() - discountAmount;
    }

    /** 저장된 단가나 할인액이 바뀌었으면 true를 반환한다. */
    public boolean applyPrice(long unitPrice, long discountAmount, Instant now) {
        if (status != Status.PENDING
                || unitPrice <= 0
                || discountAmount < 0
                || discountAmount > Math.multiplyExact(unitPrice, quantity)) {
            throw new IllegalArgumentException("주문 품목에 적용할 수 없는 금액입니다.");
        }
        if (this.unitPrice == unitPrice && this.discountAmount == discountAmount) {
            return false;
        }
        this.unitPrice = unitPrice;
        this.discountAmount = discountAmount;
        updatedAt = now;
        return true;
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
