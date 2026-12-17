package com.shoppinglive.commercecore.refund.service;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RefundAmountAllocationTest {
    @Test
    @DisplayName("먼저 신청한 수량에 잔여 원을 배정하고 품목 총액을 보존한다")
    void allocatesExtraWonFirst() {
        assertThat(RefundAmountAllocation.allocate(8000, 3, 1)).isEqualTo(2667);
        assertThat(RefundAmountAllocation.allocate(5333, 2, 1)).isEqualTo(2667);
        assertThat(RefundAmountAllocation.allocate(2666, 1, 1)).isEqualTo(2666);
        assertThat(RefundAmountAllocation.allocate(8000, 3, 2)).isEqualTo(5334);
    }

    @Test
    @DisplayName("0원과 최대 금액을 정수 오버플로 없이 배정한다")
    void handlesBoundaryAmounts() {
        assertThat(RefundAmountAllocation.allocate(0, 1, 1)).isZero();
        assertThat(RefundAmountAllocation.allocate(Long.MAX_VALUE, 3, 3)).isEqualTo(Long.MAX_VALUE);
    }
}
