package com.shoppinglive.commercecore.refund.entity;

import jakarta.persistence.Embeddable;
import java.io.Serializable;
import lombok.*;

@Embeddable
@Getter
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class RefundItemId implements Serializable {
    private long refundRequestId;
    private long orderItemId;
}
