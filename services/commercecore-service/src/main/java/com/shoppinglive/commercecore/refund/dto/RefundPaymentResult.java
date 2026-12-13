package com.shoppinglive.commercecore.refund.dto;

import com.shoppinglive.commercecore.refund.entity.RefundStatus;

/** 원요청 금액은 실제 지급액과 구분한다. 실패·미확정 결과도 저장된 접수 금액과 대조한다. */
public record RefundPaymentResult(
        String orderRef, long requestId, long requestedAmount, RefundStatus status) {}
