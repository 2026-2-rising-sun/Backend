package com.shoppinglive.commercecore.sku.entity;

import com.shoppinglive.commercecore.sku.exception.InsufficientSkuStockException;
import com.shoppinglive.commercecore.sku.exception.InvalidSkuInitializationException;
import com.shoppinglive.commercecore.sku.exception.InvalidSkuUpdateException;
import com.shoppinglive.commercecore.sku.exception.SkuSaleEndedException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "sku")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Sku {
    @Id
    @Column(name = "sku_id", nullable = false, updatable = false)
    private long skuId;

    @Column(name = "product_id", nullable = false, updatable = false)
    private long productId;

    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "seller_id", nullable = false, updatable = false, length = 36)
    private UUID sellerId;

    @Column(name = "price", nullable = false)
    private long price;

    @Column(name = "available", nullable = false)
    private int available;

    @Column(name = "reserved", nullable = false)
    private int reserved;

    @Column(name = "is_sale_ended", nullable = false)
    private boolean saleEnded;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "price_version", nullable = false)
    private long priceVersion;

    @Column(name = "inventory_version", nullable = false)
    private long inventoryVersion;

    // 마지막 재고 이벤트 뒤 가용 재고가 바뀌었는지. InventorySnapshotBatch가 이벤트를 남긴 뒤 지운다.
    @Column(name = "inventory_dirty", nullable = false)
    private boolean inventoryDirty;

    /** 품절이 풀렸지만 아직 재입고 이벤트를 저장하지 않았다. */
    @Column(name = "restock_pending", nullable = false)
    private boolean restockPending;

    public static Sku create(
            final long skuId,
            final long productId,
            final UUID sellerId,
            final long price,
            final int available) {
        final boolean invalidIdentity = skuId <= 0 || productId <= 0;
        if (invalidIdentity) {
            throw new InvalidSkuInitializationException("SKU와 상품 ID는 양수여야 합니다.");
        }

        if (sellerId == null) {
            throw new InvalidSkuInitializationException("판매자 ID가 필요합니다.");
        }

        if (price <= 0) {
            throw new InvalidSkuInitializationException("판매 가격은 1원 이상이어야 합니다.");
        }

        if (available < 0) {
            throw new InvalidSkuInitializationException("가용 재고는 음수일 수 없습니다.");
        }

        final Instant initializedAt = Instant.now();
        return new Sku(
                skuId,
                productId,
                sellerId,
                price,
                available,
                0,
                false,
                initializedAt,
                initializedAt,
                0,
                0,
                false,
                false);
    }

    public boolean changePrice(final long newPrice) {
        if (newPrice <= 0) {
            throw new InvalidSkuUpdateException("판매 가격은 1원 이상이어야 합니다.");
        }
        if (price == newPrice) {
            return false;
        }

        price = newPrice;
        priceVersion++;
        updatedAt = Instant.now();
        return true;
    }

    public void adjustAvailableStock(final int quantityDelta) {
        final long adjustedAvailable = (long) available + quantityDelta;
        if (adjustedAvailable < 0 || adjustedAvailable + reserved > Integer.MAX_VALUE) {
            throw new InvalidSkuUpdateException("조정 후 재고가 저장 가능한 범위를 벗어났습니다.");
        }
        if (quantityDelta == 0) {
            return;
        }

        changeAvailable((int) adjustedAvailable);
    }

    public void endSale() {
        if (saleEnded) {
            return;
        }

        saleEnded = true;
        updatedAt = Instant.now();
    }

    public void reserve(final int quantity) {
        verifyPositiveQuantity(quantity);
        if (saleEnded) {
            throw new SkuSaleEndedException(skuId);
        }
        if (quantity > available) {
            throw new InsufficientSkuStockException(skuId);
        }
        if ((long) reserved + quantity > Integer.MAX_VALUE) {
            throw new InvalidSkuUpdateException("예약 후 재고가 저장 가능한 범위를 벗어났습니다.");
        }

        reserved += quantity;
        changeAvailable(available - quantity);
    }

    public void consume(final int quantity) {
        verifyReservedQuantity(quantity);
        reserved -= quantity;
        updatedAt = Instant.now();
    }

    public void release(final int quantity) {
        verifyReservedQuantity(quantity);
        if ((long) available + quantity > Integer.MAX_VALUE) {
            throw new InvalidSkuUpdateException("해제 후 가용 재고가 저장 가능한 범위를 벗어났습니다.");
        }

        reserved -= quantity;
        changeAvailable(available + quantity);
    }

    public void restock(final int quantity) {
        verifyPositiveQuantity(quantity);
        adjustAvailableStock(quantity);
    }

    public void markInventoryRecorded() {
        inventoryDirty = false;
    }

    public void clearRestockPending() {
        restockPending = false;
    }

    private void changeAvailable(final int newAvailable) {
        if (available == 0 && newAvailable > 0) {
            restockPending = true;
        }
        available = newAvailable;
        inventoryVersion++;
        inventoryDirty = true;
        updatedAt = Instant.now();
    }

    private void verifyReservedQuantity(final int quantity) {
        verifyPositiveQuantity(quantity);
        if (quantity > reserved) {
            throw new InvalidSkuUpdateException("처리 수량이 예약 재고보다 많습니다.");
        }
    }

    private void verifyPositiveQuantity(final int quantity) {
        if (quantity <= 0) {
            throw new InvalidSkuUpdateException("재고 처리 수량은 1개 이상이어야 합니다.");
        }
    }
}
