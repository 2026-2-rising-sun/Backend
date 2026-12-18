package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.client.payment.ApprovalResult;
import com.shoppinglive.commercecore.order.client.payment.PaymentClient;
import com.shoppinglive.commercecore.order.dto.ApprovalStart;
import com.shoppinglive.commercecore.order.dto.OrderApproval;
import com.shoppinglive.commercecore.order.dto.OrderCheckout;
import com.shoppinglive.commercecore.order.dto.OrderPayment;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.exception.OrderAmountChangedException;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 주문 상태를 커밋한 뒤 Payment를 호출한다. 응답을 기다리는 동안 DB 잠금을 잡지 않도록 트랜잭션 안의 호출을 막는다. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class OrderCheckoutService {
    private final OrderService orderService;
    private final OrderPaymentService orderPaymentService;
    private final PaymentClient paymentClient;

    /**
     * 재고와 쿠폰을 예약하고 결제창을 연다.
     *
     * @throws OrderAmountChangedException 고객이 확인한 금액과 다를 때. 주문서면 예약 없이 금액만 갱신하므로, 고객이 현재 금액을 확인한 뒤
     *     다시 호출할 수 있다.
     */
    public OrderCheckout checkout(UUID memberId, String orderNumber, long expectedAmount) {
        OrderPayment payment;
        try {
            payment = orderPaymentService.startPayment(memberId, orderNumber, expectedAmount);
        } catch (OrderAmountChangedException changed) {
            throw new OrderAmountChangedException(
                    orderService.refreshAmount(memberId, orderNumber));
        }
        if (payment.status() != Order.Status.PENDING) {
            return new OrderCheckout(payment.status(), null);
        }
        return new OrderCheckout(payment.status(), paymentClient.openPaymentWindow(payment));
    }

    /** 승인을 한 번만 요청한다. 결과를 알 수 없으면 PROCESSING을 반환하고 이후 조회로 확인한다. */
    public OrderApproval approve(
            UUID memberId, String orderNumber, String paymentKey, String pgOrderId) {
        ApprovalStart approval = orderPaymentService.startApproval(memberId, orderNumber);
        if (!approval.started()) {
            return new OrderApproval(approval.status(), null);
        }
        ApprovalResult result =
                paymentClient.approve(
                        memberId, orderNumber, paymentKey, pgOrderId, approval.amount());
        Order.Status status =
                applyApprovalResult(approval.orderId(), approval.resultDeadline(), result);
        // 늦은 거절이면 이미 결제됐거나 새 승인이 진행 중일 수 있으므로 거절 사유를 보여 주지 않는다.
        boolean declined = status == Order.Status.PENDING || status == Order.Status.EXPIRED;
        return new OrderApproval(status, declined ? result.message() : null);
    }

    Order.Status applyApprovalResult(long orderId, Instant resultDeadline, ApprovalResult result) {
        return switch (result.outcome()) {
            case APPROVED -> orderPaymentService.confirmApproval(orderId);
            case DECLINED ->
                    orderPaymentService.declineApproval(orderId, resultDeadline, result.message());
            case UNKNOWN -> Order.Status.PROCESSING;
        };
    }
}
