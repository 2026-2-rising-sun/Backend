package com.shoppinglive.commercecore.refund.entity;

public enum RefundStatus {
    /** Payment의 확정 결과를 기다린다. 이 동안 신청한 수량은 다시 환불할 수 없다. */
    PENDING,
    SUCCEEDED,
    FAILED
}
