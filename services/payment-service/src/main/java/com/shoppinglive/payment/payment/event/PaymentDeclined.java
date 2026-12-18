package com.shoppinglive.payment.payment.event;

import com.shoppinglive.common.events.EventEnvelope;
import java.time.Instant;

/** 승인되지 않은 것이 확인된 시도의 이벤트 payload. 토픽은 {@link PaymentApproved#TOPIC}이다. */
public record PaymentDeclined(
        long paymentId,
        String orderRef,
        long amount,
        String pgOrderId,
        String pgProvider,
        String code,
        Instant declinedAt) {
    public static final String EVENT_TYPE = "PaymentDeclined";

    public EventEnvelope<PaymentDeclined> envelope() {
        return EventEnvelope.create(EVENT_TYPE, 1, "payment-service", orderRef, declinedAt, this);
    }
}
