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
}
