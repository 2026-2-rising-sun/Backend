package com.shoppinglive.commercecore.order.entity;

import com.shoppinglive.common.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 한 SKU의 주문 항목. 단가와 수량은 주문 시점의 값이며, 주문서에 쿠폰을 적용할 때 할인액과 실결제액이 확정된다. 같은 주문서의 항목은 {@link
 * PaymentGroup}으로 연결된다.
 */
@Entity
@Table(
        name = "orders",
        uniqueConstraints = {
            @UniqueConstraint(name = "uk_orders_order_number", columnNames = "order_number"),
            @UniqueConstraint(
                    name = "uk_orders_member_idempotency",
                    columnNames = {"member_id", "idempotency_key"})
        })
public class Order extends BaseEntity {

    @Column(name = "order_number", nullable = false, updatable = false, length = 64)
    private String orderNumber;

    @Column(name = "sales_info_id", updatable = false)
    private Long salesInfoId;

    @Column(name = "quantity", nullable = false, updatable = false)
    private Integer quantity;

    @Column(name = "unit_price", nullable = false, updatable = false)
    private Long unitPrice;

    @Column(name = "total_amount", nullable = false, updatable = false)
    private Long totalAmount;

    @Column(name = "discount_amount", nullable = false)
    private Long discountAmount;

    @Column(name = "payable_amount", nullable = false)
    private Long payableAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private OrderStatus status;

    @Column(name = "buyer_name", nullable = false, updatable = false, length = 64)
    private String buyerName;

    @Column(name = "buyer_phone", nullable = false, updatable = false, length = 32)
    private String buyerPhone;

    @Column(name = "member_id", nullable = false, updatable = false, length = 36)
    private String memberId;

    @Column(name = "product_name_snapshot", nullable = false, updatable = false, length = 255)
    private String productNameSnapshot;

    @Column(name = "idempotency_key", updatable = false, length = 64)
    private String idempotencyKey;

    @Column(name = "source_cart_item_id", updatable = false)
    private Long sourceCartItemId;

    @Column(name = "requested_total_amount", updatable = false)
    private Long requestedTotalAmount;

    @Column(name = "expires_at", updatable = false)
    private Instant expiresAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @jakarta.persistence.ManyToOne(fetch = jakarta.persistence.FetchType.EAGER)
    @jakarta.persistence.JoinColumn(name = "payment_group_id")
    private com.shoppinglive.commercecore.order.entity.PaymentGroup paymentGroup;

    @Column(name = "source_cart_item_version", updatable = false)
    private Long sourceCartItemVersion;

    public com.shoppinglive.commercecore.order.entity.PaymentGroup getPaymentGroup() {
        return paymentGroup;
    }

    public void attachGroup(
            com.shoppinglive.commercecore.order.entity.PaymentGroup group, Long cartVersion) {
        paymentGroup = group;
        sourceCartItemVersion = cartVersion;
    }

    public Long getSourceCartItemVersion() {
        return sourceCartItemVersion;
    }

    public void recordSourceCartVersion(Long version) {
        sourceCartItemVersion = version;
    }

    @Column(name = "sku_id", updatable = false)
    private Long skuId;

    @Column(name = "product_id_snapshot", updatable = false)
    private Long productIdSnapshot;

    @Column(name = "seller_id_snapshot", updatable = false, length = 36)
    private String sellerIdSnapshot;

    @Column(name = "main_image_snapshot", updatable = false, length = 2048)
    private String mainImageSnapshot;

    @Column(name = "selected_options_snapshot", updatable = false, columnDefinition = "TEXT")
    private String selectedOptionsSnapshot;

    public Long getSkuId() {
        return skuId;
    }

    public Long getTradeSkuId() {
        if (skuId == null) {
            return salesInfoId;
        }
        return skuId;
    }

    public Long getProductIdSnapshot() {
        return productIdSnapshot;
    }

    public String getSellerIdSnapshot() {
        return sellerIdSnapshot;
    }

    public String getMainImageSnapshot() {
        return mainImageSnapshot;
    }

    public String getSelectedOptionsSnapshot() {
        return selectedOptionsSnapshot;
    }

    public static Order createForSku(
            String orderNumber,
            Long skuId,
            Long productId,
            String sellerId,
            int quantity,
            long unitPrice,
            String buyerName,
            String buyerPhone,
            String memberId,
            String productNameSnapshot,
            String idempotencyKey,
            Instant expiresAt,
            Long sourceCartItemId,
            Long requestedTotalAmount,
            long discountAmount) {
        Order order =
                new Order(
                        orderNumber,
                        null,
                        skuId,
                        quantity,
                        unitPrice,
                        buyerName,
                        buyerPhone,
                        memberId,
                        productNameSnapshot,
                        idempotencyKey,
                        expiresAt,
                        sourceCartItemId,
                        requestedTotalAmount,
                        discountAmount);
        order.productIdSnapshot = Objects.requireNonNull(productId);
        order.sellerIdSnapshot = sellerId;
        return order;
    }

    public static Order sheetItem(
            String number,
            Long skuId,
            Long legacySalesId,
            Long productId,
            int quantity,
            long price,
            String name,
            String seller,
            String image,
            String buyer,
            String phone,
            String member,
            PaymentGroup group,
            Long cartId,
            Long cartVersion) {
        Order item =
                new Order(
                        number,
                        null,
                        skuId,
                        quantity,
                        price,
                        buyer,
                        phone,
                        member,
                        name,
                        null,
                        group.getExpiresAt(),
                        cartId,
                        null,
                        0L);
        item.salesInfoId = legacySalesId;
        item.productIdSnapshot = productId;
        item.sellerIdSnapshot = seller;
        item.mainImageSnapshot = image;
        item.attachGroup(group, cartVersion);
        return item;
    }

    protected Order() {
        // JPA 전용
    }

    /**
     * 새 주문을 생성한다 (초기 상태 = {@link OrderStatus#PENDING_PAYMENT}).
     *
     * <p>주문 생성 유스케이스(주문 2)에서 사용한다. 본 이슈(주문 3, 조회) 는 test setup 에서만 호출한다.
     */
    public Order(
            String orderNumber,
            Long salesInfoId,
            int quantity,
            long unitPrice,
            String buyerName,
            String buyerPhone,
            String memberId,
            String productNameSnapshot,
            String idempotencyKey,
            Instant expiresAt) {
        this(
                orderNumber,
                salesInfoId,
                quantity,
                unitPrice,
                buyerName,
                buyerPhone,
                memberId,
                productNameSnapshot,
                idempotencyKey,
                expiresAt,
                null,
                null);
    }

    public Order(
            String orderNumber,
            Long salesInfoId,
            int quantity,
            long unitPrice,
            String buyerName,
            String buyerPhone,
            String memberId,
            String productNameSnapshot,
            String idempotencyKey,
            Instant expiresAt,
            Long sourceCartItemId,
            Long requestedTotalAmount) {
        this(
                orderNumber,
                salesInfoId,
                quantity,
                unitPrice,
                buyerName,
                buyerPhone,
                memberId,
                productNameSnapshot,
                idempotencyKey,
                expiresAt,
                sourceCartItemId,
                requestedTotalAmount,
                0L);
    }

    public Order(
            String orderNumber,
            Long salesInfoId,
            int quantity,
            long unitPrice,
            String buyerName,
            String buyerPhone,
            String memberId,
            String productNameSnapshot,
            String idempotencyKey,
            Instant expiresAt,
            Long sourceCartItemId,
            Long requestedTotalAmount,
            long discountAmount) {
        this(
                orderNumber,
                salesInfoId,
                null,
                quantity,
                unitPrice,
                buyerName,
                buyerPhone,
                memberId,
                productNameSnapshot,
                idempotencyKey,
                expiresAt,
                sourceCartItemId,
                requestedTotalAmount,
                discountAmount);
    }

    private Order(
            String orderNumber,
            Long salesInfoId,
            Long skuId,
            int quantity,
            long unitPrice,
            String buyerName,
            String buyerPhone,
            String memberId,
            String productNameSnapshot,
            String idempotencyKey,
            Instant expiresAt,
            Long sourceCartItemId,
            Long requestedTotalAmount,
            long discountAmount) {
        if (orderNumber == null || orderNumber.isBlank()) {
            throw new IllegalArgumentException("orderNumber는 비어 있을 수 없습니다.");
        }
        if (skuId == null && salesInfoId == null) {
            throw new IllegalArgumentException("salesInfoId는 필수입니다.");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity는 양수여야 합니다: " + quantity);
        }
        if (unitPrice <= 0L) {
            throw new IllegalArgumentException("unitPrice는 양수여야 합니다: " + unitPrice);
        }
        if (buyerName == null || buyerName.isBlank()) {
            throw new IllegalArgumentException("buyerName은 비어 있을 수 없습니다.");
        }
        if (buyerPhone == null || buyerPhone.isBlank()) {
            throw new IllegalArgumentException("buyerPhone은 비어 있을 수 없습니다.");
        }
        if (memberId == null || memberId.isBlank()) {
            throw new IllegalArgumentException("memberId는 비어 있을 수 없습니다.");
        }
        if (productNameSnapshot == null || productNameSnapshot.isBlank()) {
            throw new IllegalArgumentException("productNameSnapshot은 비어 있을 수 없습니다.");
        }
        this.orderNumber = orderNumber;
        this.salesInfoId = salesInfoId;
        this.skuId = skuId;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
        this.totalAmount = OrderAmounts.total(unitPrice, quantity);
        if (discountAmount < 0 || discountAmount > this.totalAmount) {
            throw new IllegalArgumentException("discountAmount는 0 이상 totalAmount 이하여야 합니다.");
        }
        this.discountAmount = discountAmount;
        this.payableAmount = this.totalAmount - discountAmount;
        this.status = OrderStatus.PENDING_PAYMENT;
        this.buyerName = buyerName;
        this.buyerPhone = buyerPhone;
        this.memberId = UUID.fromString(memberId).toString();
        this.sourceCartItemId = sourceCartItemId;
        this.requestedTotalAmount = requestedTotalAmount;
        this.productNameSnapshot = productNameSnapshot;
        this.idempotencyKey = idempotencyKey;
        this.expiresAt = expiresAt;
    }

    public String getOrderNumber() {
        return orderNumber;
    }

    public Long getSalesInfoId() {
        return salesInfoId;
    }

    public Integer getQuantity() {
        return quantity;
    }

    public Long getUnitPrice() {
        return unitPrice;
    }

    public Long getTotalAmount() {
        return totalAmount;
    }

    public Long getDiscountAmount() {
        return discountAmount;
    }

    public Long getPayableAmount() {
        return payableAmount;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public String getBuyerName() {
        return buyerName;
    }

    public String getBuyerPhone() {
        return buyerPhone;
    }

    public String getMemberId() {
        return memberId;
    }

    public Long getRequestedTotalAmount() {
        return requestedTotalAmount;
    }

    public Long getSourceCartItemId() {
        return sourceCartItemId;
    }

    public String getProductNameSnapshot() {
        return productNameSnapshot;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public Long getVersion() {
        return version;
    }

    public void applyDiscount(long discount) {
        discountAmount = discount;
        payableAmount = totalAmount - discount;
    }
}
