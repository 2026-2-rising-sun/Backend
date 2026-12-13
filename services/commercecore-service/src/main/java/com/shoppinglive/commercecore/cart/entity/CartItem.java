package com.shoppinglive.commercecore.cart.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(
        name = "cart_item",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_cart_member_sku",
                        columnNames = {"member_id", "sku_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CartItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "member_id", nullable = false, updatable = false, length = 36)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    private UUID memberId;

    @Column(name = "sku_id", nullable = false, updatable = false)
    private long skuId;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public CartItem(UUID memberId, long skuId, int quantity) {
        this.memberId = memberId;
        if (skuId <= 0) {
            throw new IllegalArgumentException("SKU ID는 양수여야 합니다.");
        }
        this.skuId = skuId;
        changeQuantity(quantity);
        createdAt = updatedAt;
    }

    public void changeQuantity(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("장바구니 수량은 양수여야 합니다.");
        }
        this.quantity = quantity;
        updatedAt = Instant.now();
    }
}
