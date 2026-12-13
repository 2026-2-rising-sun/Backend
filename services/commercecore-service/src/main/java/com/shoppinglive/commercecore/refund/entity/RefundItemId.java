package com.shoppinglive.commercecore.refund.entity;

import jakarta.persistence.Embeddable;

import lombok.*;

import java.io.Serializable;

@Embeddable
@Getter
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class RefundItemId implements Serializable {
    private long refundRequestId;
    private long orderItemId;
}
