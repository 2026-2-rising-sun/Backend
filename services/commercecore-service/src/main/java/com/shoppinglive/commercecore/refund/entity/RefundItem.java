package com.shoppinglive.commercecore.refund.entity;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "refund_item")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class RefundItem {
    @EmbeddedId private RefundItemId id;
    private int quantity;
    private long refundAmount;

    /** 그 판매자 상품이 전부 환불되는 요청의 한 품목 줄에만 배송비가 들어간다. */
    private long shippingAmount;

    public void chargeShipping(long amount) {
        shippingAmount = amount;
    }
}
