package com.shoppinglive.commercecore.order.entity;

import com.shoppinglive.commercecore.coupon.exception.InvalidCouponException;
import com.shoppinglive.commercecore.order.exception.OrderNotEditableException;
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
import java.util.List;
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
        DRAFT,
        PENDING,
        PROCESSING,
        PAID,
        // 이전에 고객 취소로 종료된 주문을 조회하기 위한 상태다.
        CANCELLED,
        EXPIRED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "order_number", nullable = false, length = 64, unique = true)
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

    @Column(name = "shipping_fee", nullable = false)
    private long shippingFee;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "processing_expires_at")
    private Instant processingExpiresAt;

    /** 환불 가능 기간의 시작이다. 결제된 주문에만 있다. */
    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public static Order create(UUID memberId, String requestKey, boolean cartOrder, Instant now) {
        Order order = new Order();
        order.memberId = memberId;
        order.requestKey = requestKey;
        order.cartOrder = cartOrder;
        order.orderNumber = newOrderNumber();
        order.status = Status.DRAFT;
        order.createdAt = order.updatedAt = now;
        return order;
    }

    /** 판매자마다 배송비를 한 번 부과한다. 무료배송 기준은 없다. */
    public static final long SHIPPING_FEE_PER_SELLER = 3_000;

    public void updateAmounts(List<OrderItem> items, int sellerCount, Instant now) {
        if (status != Status.DRAFT) {
            throw new IllegalStateException("주문서에서만 결제 금액을 바꿀 수 있습니다.");
        }
        long total = 0;
        long discount = 0;
        for (OrderItem item : items) {
            total = Math.addExact(total, item.grossAmount());
            discount = Math.addExact(discount, item.getDiscountAmount());
        }
        // Payment는 1원 이상만 승인한다. 상품 가격은 1원 이상이므로 할인이 클 때만 0원이 된다.
        if (total <= discount) {
            throw new InvalidCouponException("결제 금액은 1원 이상이어야 합니다.");
        }
        totalAmount = total;
        discountAmount = discount;
        shippingFee = Math.multiplyExact(SHIPPING_FEE_PER_SELLER, (long) sellerCount);
        updatedAt = now;
    }

    public long paymentAmount() {
        return totalAmount - discountAmount + shippingFee;
    }

    public void startPayment(Instant now, Instant deadline) {
        if (status != Status.DRAFT) {
            throw new IllegalStateException("주문서에서만 결제를 시작할 수 있습니다.");
        }
        expiresAt = deadline;
        changeStatus(Status.PENDING, now);
    }

    /** 이전 결제창의 인증으로 승인할 수 없도록 주문번호를 새로 발급한다. */
    public void returnToDraft(Instant now) {
        if (status != Status.PENDING || !now.isBefore(expiresAt)) {
            throw new OrderNotEditableException("결제 기한이 남은 주문만 주문서로 되돌릴 수 있습니다.");
        }
        orderNumber = newOrderNumber();
        expiresAt = null;
        changeStatus(Status.DRAFT, now);
    }

    public void startApproval(Instant now, Instant deadline) {
        if (status != Status.PENDING || !now.isBefore(expiresAt)) {
            throw new IllegalStateException("승인을 시작할 수 없는 주문입니다.");
        }
        processingExpiresAt = deadline;
        changeStatus(Status.PROCESSING, now);
    }

    public boolean pay(Instant now) {
        if (status == Status.PAID) {
            return false;
        }
        if (status != Status.PROCESSING || !now.isBefore(processingExpiresAt)) {
            throw new IllegalStateException("승인 대기 중인 주문만 결제를 확정할 수 있습니다.");
        }
        paidAt = now;
        changeStatus(Status.PAID, now);
        return true;
    }

    /** 결제되지 않은 것이 확실할 때만 호출한다. 결제 기한이 지났으면 EXPIRED로 끝낸다. */
    public void declineApproval(Instant now) {
        if (status != Status.PROCESSING) {
            throw new IllegalStateException("승인 대기 중인 주문만 거절을 반영할 수 있습니다.");
        }
        processingExpiresAt = null;
        changeStatus(now.isBefore(expiresAt) ? Status.PENDING : Status.EXPIRED, now);
    }

    public boolean expireIfDue(Instant now) {
        boolean paymentOverdue = status == Status.PENDING && !now.isBefore(expiresAt);
        boolean approvalOverdue = status == Status.PROCESSING && !now.isBefore(processingExpiresAt);
        if (!paymentOverdue && !approvalOverdue) {
            return false;
        }
        changeStatus(Status.EXPIRED, now);
        return true;
    }

    private static String newOrderNumber() {
        return "PG-" + UUID.randomUUID();
    }

    private void changeStatus(Status next, Instant now) {
        status = next;
        updatedAt = now;
    }
}
