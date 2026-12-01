package com.shoppinglive.payment.client;

import com.shoppinglive.payment.client.toss.TossResult;

public interface PgClient {
    TossResult confirm(String paymentKey, String orderId, long amount, String idempotencyKey);

    TossResult getPayment(String paymentKey);

    TossResult cancel(String paymentKey, String cancelReason, String idempotencyKey);

    TossResult cancel(
            String paymentKey, String cancelReason, String idempotencyKey, Long cancelAmount);
}
