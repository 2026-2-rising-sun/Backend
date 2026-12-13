package com.shoppinglive.commercecore.refund.service;

import java.time.Instant;
import java.util.UUID;

/** 주문의 승인·시스템 보상 경계와 환불 전송을 연결하는 계약이다. */
public interface RefundPaymentAccess {
    /** 고객 환불 가능 결제인지 확인하고 승인 시각을 반환한다. */
    Instant requireRefundableApproval(UUID memberId, String orderRef);

    /** 접수와 같은 트랜잭션에 전송 대상을 기록한다. 실제 외부 전송은 커밋 뒤 수행한다. */
    void enqueue(String orderRef, long requestId, long amount);
}
