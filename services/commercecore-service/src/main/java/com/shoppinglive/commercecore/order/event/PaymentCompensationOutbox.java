package com.shoppinglive.commercecore.order.event;

import com.shoppinglive.commercecore.order.dto.SellerAmount;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.outbox.EventOutbox;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 승인 결과를 모른 채 만료한 주문의 환불 요청을 주문 만료와 같은 트랜잭션에 저장한다. */
@Component
@RequiredArgsConstructor
public class PaymentCompensationOutbox {
    private static final String TOPIC = "commerce.refund.requests.v1";

    private final EventOutbox eventOutbox;

    public void record(Order order, List<SellerAmount> sellerAmounts, Instant now) {
        String orderNumber = order.getOrderNumber();
        CompensationRequest request =
                new CompensationRequest(
                        // 같은 주문의 보상은 다시 보내도 한 번만 처리되도록 ID를 고정한다.
                        "comp-" + orderNumber,
                        orderNumber,
                        "SYSTEM_COMPENSATION",
                        "APPROVAL_UNKNOWN",
                        "KRW",
                        order.paymentAmount(),
                        sellerAmounts,
                        now);
        eventOutbox.storeEvent(
                TOPIC,
                EventEnvelope.create(
                        "RefundRequested", 1, "commercecore-service", orderNumber, now, request));
    }

    private record CompensationRequest(
            String refundRequestId,
            String orderRef,
            String purpose,
            String reason,
            String currency,
            long amount,
            List<SellerAmount> items,
            Instant requestedAt) {}
}
