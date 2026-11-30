package com.shoppinglive.commercecore.sku.entity;

import com.shoppinglive.commercecore.sales.exception.InsufficientStockException;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;

@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "sku")
public class Sku {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Getter
    @Column(name = "id")
    private Long skuId;

    @Column(nullable = false)
    @Getter
    private Long productId;

    @Column(nullable = false)
    @Getter
    private long price;

    @Column(nullable = false)
    @Getter
    private int available;

    @Column(nullable = false)
    @Getter
    private int reserved;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    @Getter
    private SkuSaleStatus saleStatus;

    @Getter
    @Column(nullable = false)
    private long snapshotVersion = 1;

    @Column(nullable = false, length = 255)
    @Getter
    private String productNameSnapshot;

    @Column(length = 255)
    private String optionLabel;

    // 최초 메타데이터 수정 시각의 DB 기본값과 같은 트랜잭션 시각을 사용한다.
    @Generated(sql = "current_timestamp")
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @Column(nullable = false, updatable = false)
    @ColumnDefault("0")
    private long metadataProductVersion;

    @Column(nullable = false)
    @ColumnDefault("0")
    private long inventoryVersion;

    @Column(nullable = false)
    @ColumnDefault("CURRENT_TIMESTAMP")
    private Instant inventoryChangedAt;

    private Instant deletedAt;

    public void advanceSnapshotVersion() {
        snapshotVersion++;
    }

    private Sku(
            Long productId,
            long price,
            int available,
            String productName,
            SkuSaleStatus status,
            String optionLabel) {
        if (price <= 0 || available < 0) {
            throw new IllegalArgumentException("가격·초기 재고가 올바르지 않습니다.");
        }
        this.productId = productId;
        this.price = price;
        this.available = available;
        this.productNameSnapshot = productName;
        this.saleStatus = status;
        this.optionLabel = optionLabel;
        updatedAt = Instant.now();
        inventoryChangedAt = updatedAt;
    }

    public static Sku create(Long productId, long price, int available, String productName) {
        if (productName == null || productName.length() > 255) {
            throw new IllegalArgumentException("상품명이 올바르지 않습니다.");
        }
        return new Sku(productId, price, available, productName, SkuSaleStatus.READY, null);
    }

    public static Sku createOnSale(
            Long productId, long price, int available, String productName, String optionLabel) {
        return new Sku(
                productId, price, available, productName, SkuSaleStatus.ON_SALE, optionLabel);
    }

    public boolean changePrice(long price) {
        if (price <= 0) throw new IllegalArgumentException("가격은 KRW 1원 이상이어야 합니다.");
        if (this.price == price) return false;
        this.price = price;
        updatedAt = Instant.now();
        return true;
    }

    public boolean changeSaleStatus(SkuSaleStatus status) {
        if (status == null || status == SkuSaleStatus.READY) {
            throw new IllegalArgumentException("판매자는 ON_SALE 또는 PRIVATE만 지정할 수 있습니다.");
        }
        if (saleStatus == status) return false;
        saleStatus = status;
        updatedAt = Instant.now();
        return true;
    }

    public void adjustAvailable(int delta) {
        if (delta == 0) return;
        if (!canAdjustAvailable(delta)) {
            throw new InsufficientStockException("재고 증감 범위를 벗어났습니다: skuId=" + skuId);
        }
        available += delta;
        recordInventoryChange();
    }

    public void reserve(int quantity) {
        requirePositiveQuantity(quantity);
        if (saleStatus != SkuSaleStatus.ON_SALE
                || available < quantity
                || (long) reserved + quantity > Integer.MAX_VALUE) {
            throw new InsufficientStockException("판매 상태 또는 예약 가능 재고가 부족합니다: skuId=" + skuId);
        }
        available -= quantity;
        reserved += quantity;
        recordInventoryChange();
    }

    public void consume(int quantity) {
        requirePositiveQuantity(quantity);
        if (reserved < quantity)
            throw new IllegalStateException("소진할 예약 재고가 부족합니다: skuId=" + skuId);
        reserved -= quantity;
        recordInventoryChange();
    }

    public void release(int quantity) {
        requirePositiveQuantity(quantity);
        if (!canRelease(quantity)) {
            throw new IllegalStateException("해제할 예약 재고가 부족하거나 복구 범위를 벗어났습니다: skuId=" + skuId);
        }
        available += quantity;
        reserved -= quantity;
        recordInventoryChange();
    }

    public boolean canRelease(long quantity) {
        return quantity > 0 && quantity <= reserved && quantity <= Integer.MAX_VALUE - available;
    }

    public void restock(int quantity) {
        requirePositiveQuantity(quantity);
        if (!canAdjustAvailable(quantity)) {
            throw new IllegalStateException("환불 재고 복구 범위를 벗어났습니다: skuId=" + skuId);
        }
        available += quantity;
        recordInventoryChange();
    }

    private boolean canAdjustAvailable(int delta) {
        long remaining = (long) available + delta;
        return remaining >= 0 && remaining + reserved <= Integer.MAX_VALUE;
    }

    private static void requirePositiveQuantity(int quantity) {
        if (quantity <= 0) throw new IllegalArgumentException("수량은 양수여야 합니다.");
    }

    private void recordInventoryChange() {
        inventoryVersion++;
        inventoryChangedAt = Instant.now();
        updatedAt = inventoryChangedAt;
    }
}
