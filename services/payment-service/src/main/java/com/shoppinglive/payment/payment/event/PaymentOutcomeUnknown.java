package com.shoppinglive.payment.payment.event;

import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.payment.payment.entity.Payment;
import java.time.Instant;

/** 승인 결과를 받지 못한 시도의 이벤트 payload. 토픽은 {@link PaymentApproved#TOPIC}이다. */
public record PaymentOutcomeUnknown(
        long paymentId,
        String orderRef,
        long amount,
        String pgOrderId,
        String pgProvider,
        Instant unknownAt) {
    public static final String EVENT_TYPE = "PaymentOutcomeUnknown";

    public static PaymentOutcomeUnknown of(Payment payment, Instant unknownAt) {
        return new PaymentOutcomeUnknown(
                payment.getId(),
                payment.getOrderRef(),
                payment.getAmount(),
                payment.getPgOrderId(),
                payment.getPgProvider(),
                unknownAt);
    }

    public EventEnvelope<PaymentOutcomeUnknown> envelope() {
        return EventEnvelope.create(EVENT_TYPE, 1, "payment-service", orderRef, unknownAt, this);
    }
}
