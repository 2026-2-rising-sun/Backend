package com.shoppinglive.payment.client;

import com.shoppinglive.payment.client.toss.TossResult;

public interface PgClient {
    TossResult confirm(String paymentKey, String orderId, long amount, String idempotencyKey);

    TossResult getPayment(String paymentKey);

    /** HALF_OPEN 시험 조회(PAY-CB-04). 없는 결제를 조회하고 deadline에서 끊는다. */
    TossResult probe(java.time.Duration deadline);

    TossResult cancel(String paymentKey, String cancelReason, String idempotencyKey);

    TossResult cancel(
            String paymentKey, String cancelReason, String idempotencyKey, Long cancelAmount);
}
