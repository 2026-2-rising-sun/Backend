package com.shoppinglive.commercecore.refund.service;

final class RefundAmountAllocation {
    private RefundAmountAllocation() {}

    static long allocate(long remainingAmount, int remainingQuantity, int quantity) {
        if (remainingAmount < 0 || quantity <= 0 || quantity > remainingQuantity) {
            throw new IllegalArgumentException("잔여 금액과 신청 수량을 확인하세요.");
        }
        long unitAmount = remainingAmount / remainingQuantity;
        long extraUnits = remainingAmount % remainingQuantity;
        return unitAmount * quantity + Math.min(extraUnits, quantity);
    }
}
