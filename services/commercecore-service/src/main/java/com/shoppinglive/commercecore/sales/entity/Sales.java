package com.shoppinglive.commercecore.sales.entity;

import com.shoppinglive.common.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** SKU 전환 전의 판매정보. 과거 주문과 판매 식별자를 연결한다. */
@Entity
@Table(name = "sales_info")
public class Sales extends BaseEntity {

    @Column(name = "product_id", nullable = false, updatable = false, unique = true)
    private Long productId;

    @Column(name = "product_name_snapshot", nullable = false, length = 255)
    private String productName = "";

    @Column(name = "price", nullable = false)
    private Long price;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private SalesStatus status;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "snapshot_version", nullable = false, updatable = false)
    private long snapshotVersion = 1;

    protected Sales() {
        // JPA 전용
    }

    public Sales(Long productId, Long price, SalesStatus status) {
        this.productId = productId;
        this.price = price;
        this.status = status;
    }

    public Long getProductId() {
        return productId;
    }

    public Long getPrice() {
        return price;
    }

    public SalesStatus getStatus() {
        return status;
    }

    public Long getVersion() {
        return version;
    }
}
