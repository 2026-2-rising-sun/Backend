package com.shoppinglive.commercecore.order.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(
        name = "orders",
        uniqueConstraints = @UniqueConstraint(columnNames = {"member_id", "request_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Order {
    public enum Status {
        PENDING,
        PROCESSING,
        PAID,
        // 이전에 고객 취소로 종료된 주문을 조회하기 위한 상태다.
        CANCELLED,
        EXPIRED,
        COMPENSATION_PENDING
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "order_number", nullable = false, updatable = false, length = 64, unique = true)
    private String orderNumber;

    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "member_id", nullable = false, updatable = false, length = 36)
    private UUID memberId;

    @Column(name = "request_key", nullable = false, updatable = false, length = 128)
    private String requestKey;

    @Column(name = "is_cart_order", nullable = false, updatable = false)
    private boolean cartOrder;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private Status status;

    @Column(name = "total_amount", nullable = false)
    private long totalAmount;

    @Column(name = "discount_amount", nullable = false)
    private long discountAmount;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "processing_expires_at")
    private Instant processingExpiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public static Order create(
            UUID memberId, String requestKey, boolean cartOrder, Instant now, Instant expiresAt) {
        Order order = new Order();
        order.memberId = memberId;
        order.requestKey = requestKey;
        order.cartOrder = cartOrder;
        order.orderNumber = "PG-" + UUID.randomUUID();
        order.status = Status.PENDING;
        order.createdAt = order.updatedAt = now;
        order.expiresAt = expiresAt;
        return order;
    }

    public void include(OrderItem item) {
        totalAmount = Math.addExact(totalAmount, item.grossAmount());
        discountAmount = Math.addExact(discountAmount, item.getDiscountAmount());
    }

    public boolean startApproval(Instant now, Instant deadline) {
        if (status == Status.PROCESSING) {
            return false;
        }
        if (status != Status.PENDING || !now.isBefore(expiresAt)) {
            throw new IllegalStateException("승인을 시작할 수 없는 주문입니다.");
        }
        processingExpiresAt = deadline;
        changeStatus(Status.PROCESSING, now);
        return true;
    }

    public boolean pay(Instant now) {
        if (status == Status.PAID) {
            return false;
        }
        if (status != Status.PROCESSING || !now.isBefore(processingExpiresAt)) {
            throw new IllegalStateException("승인 대기 중인 주문만 결제를 확정할 수 있습니다.");
        }
        changeStatus(Status.PAID, now);
        return true;
    }

    public boolean expireIfDue(Instant now) {
        if (status == Status.PENDING && !now.isBefore(expiresAt)) {
            changeStatus(Status.EXPIRED, now);
            return true;
        }
        if (status == Status.PROCESSING && !now.isBefore(processingExpiresAt)) {
            changeStatus(Status.COMPENSATION_PENDING, now);
            return true;
        }
        return false;
    }

    public boolean finishCompensation(Instant now) {
        if (status == Status.EXPIRED) {
            return false;
        }
        if (status != Status.COMPENSATION_PENDING) {
            throw new IllegalStateException("시스템 보상 결과를 기다리는 주문만 종료할 수 있습니다.");
        }
        changeStatus(Status.EXPIRED, now);
        return true;
    }

    private void changeStatus(Status next, Instant now) {
        status = next;
        updatedAt = now;
    }
}
