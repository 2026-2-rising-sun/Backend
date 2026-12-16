package com.shoppinglive.commercecore.refund.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RefundRequestIdTest {
    @Test
    @DisplayName("하이픈이 있는 주문번호도 그대로 되돌리고 번호가 17자리여도 Payment의 64자 제한을 지킨다")
    void keepsOrderNumberWithinPaymentLimit() {
        RefundRequestId requestId =
                new RefundRequestId("PG-" + UUID.randomUUID(), 99_999_999_999_999_999L);
        assertThat(requestId.value()).hasSizeLessThanOrEqualTo(64);
        assertThat(RefundRequestId.parse(requestId.value())).isEqualTo(requestId);
    }
}
