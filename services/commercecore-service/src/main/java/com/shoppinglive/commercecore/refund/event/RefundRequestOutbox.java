package com.shoppinglive.commercecore.refund.event;

import com.shoppinglive.commercecore.order.dto.SellerAmount;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.outbox.EventOutbox;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 고객 환불 요청을 환불 접수와 같은 트랜잭션에 저장한다. */
@Component
@RequiredArgsConstructor
public class RefundRequestOutbox {
    private static final String TOPIC = "commerce.refund.requests.v1";

    private final EventOutbox eventOutbox;

    public void record(
            long requestId,
            String orderNumber,
            long amount,
            List<SellerAmount> sellerAmounts,
            Instant now) {
        CustomerRefundRequest request =
                new CustomerRefundRequest(
                        new RefundRequestId(orderNumber, requestId).value(),
                        orderNumber,
                        "USER_REFUND",
                        "CUSTOMER_REQUEST",
                        "KRW",
                        amount,
                        sellerAmounts,
                        now);
        eventOutbox.storeEvent(
                TOPIC,
                EventEnvelope.create(
                        "RefundRequested", 1, "commercecore-service", orderNumber, now, request));
    }

    private record CustomerRefundRequest(
            String refundRequestId,
            String orderRef,
            String purpose,
            String reason,
            String currency,
            long amount,
            List<SellerAmount> items,
            Instant requestedAt) {}
}
