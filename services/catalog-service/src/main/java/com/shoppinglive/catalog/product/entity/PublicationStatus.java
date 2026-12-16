package com.shoppinglive.catalog.product.entity;

import com.shoppinglive.catalog.client.commercecore.SalesDisplayStatus;

public enum PublicationStatus {
    /** Core에 등록하지 못한 SKU가 있어 아직 팔 수 없다. */
    PREPARING(SalesDisplayStatus.READY),
    PUBLIC(SalesDisplayStatus.ON_SALE),
    SOLD_OUT(SalesDisplayStatus.SOLD_OUT),
    PRIVATE(SalesDisplayStatus.PRIVATE);

    private final SalesDisplayStatus displayStatus;

    PublicationStatus(SalesDisplayStatus displayStatus) {
        this.displayStatus = displayStatus;
    }

    /** 화면이 이미 사용하는 판매 상태 값. */
    public SalesDisplayStatus displayStatus() {
        return displayStatus;
    }

    /** 새 주문을 받을 수 있는 상태인지. 재고는 Core가 주문할 때 판단하므로 품절 상품도 true다. */
    public boolean orderable() {
        return this == PUBLIC || this == SOLD_OUT;
    }

    /** SKU의 등록·재고 상태에 맞춰 다시 정한다. 판매자가 숨긴 상품은 그대로 둔다. */
    public PublicationStatus recalculate(boolean allSkusRegistered, boolean anySkuAvailable) {
        if (this == PRIVATE) return PRIVATE;
        if (!allSkusRegistered) return PREPARING;
        return anySkuAvailable ? PUBLIC : SOLD_OUT;
    }
}
