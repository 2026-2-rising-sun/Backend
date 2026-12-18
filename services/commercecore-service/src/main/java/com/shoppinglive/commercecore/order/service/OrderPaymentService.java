package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.cart.service.CartService;
import com.shoppinglive.commercecore.order.dto.ApprovalStart;
import com.shoppinglive.commercecore.order.dto.OrderPayment;
import com.shoppinglive.commercecore.order.dto.SellerAmount;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.order.event.OrderEventOutbox;
import com.shoppinglive.commercecore.order.event.PaymentCompensationOutbox;
import com.shoppinglive.commercecore.order.exception.OrderAmountChangedException;
import com.shoppinglive.commercecore.order.exception.OrderNotFoundException;
import com.shoppinglive.commercecore.order.repository.OrderItemRepository;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 결제에 따른 주문 상태와 예약을 한 트랜잭션에서 바꾼다. Payment는 호출하지 않는다. */
@Service
@RequiredArgsConstructor
@Transactional
public class OrderPaymentService {
    private static final Duration APPROVAL_START_LIMIT = Duration.ofMinutes(10);
    // Payment가 멈춘 승인을 다시 확인하는 데 약 4분이 걸리므로 그보다 길게 기다린다.
    private static final Duration APPROVAL_RESULT_LIMIT = Duration.ofMinutes(5);

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderReservationService orderReservationService;
    private final SkuService skuService;
    private final CartService cartService;
    private final PaymentCompensationOutbox paymentCompensationOutbox;
    private final OrderEventOutbox orderEventOutbox;

    /**
     * 주문서의 재고와 쿠폰을 예약하고 결제 기한을 정한다. 이미 결제 대기 중이면 예약과 기한을 유지한다.
     *
     * @throws OrderAmountChangedException 고객이 확인한 금액과 다를 때. 이번 호출의 예약은 롤백되고, 이미 결제 대기 중이던 주문의 예약은
     *     유지된다.
     */
    public OrderPayment startPayment(UUID memberId, String orderNumber, long expectedAmount) {
        Order order = findOrderForUpdate(memberId, orderNumber);
        Instant now = orderRepository.databaseTime();
        expireIfDue(order, now);
        List<OrderItem> orderItems = findItems(order);
        if (order.getStatus() == Order.Status.DRAFT) {
            boolean priceChanged = orderReservationService.reserve(memberId, orderItems, now);
            order.updateAmounts(orderItems, sellerCount(orderItems), now);
            if (priceChanged || order.paymentAmount() != expectedAmount) {
                throw new OrderAmountChangedException(order.paymentAmount());
            }
            order.startPayment(now, now.plus(APPROVAL_START_LIMIT));
        } else if (order.getStatus() == Order.Status.PENDING
                && order.paymentAmount() != expectedAmount) {
            throw new OrderAmountChangedException(order.paymentAmount());
        }
        return new OrderPayment(
                memberId,
                order.getOrderNumber(),
                order.getStatus(),
                order.paymentAmount(),
                order.getExpiresAt(),
                sellerAmounts(order, orderItems));
    }

    /** 결제 대기 주문만 승인을 시작한다. 기한이 지났거나 이미 승인을 요청했으면 현재 상태만 반환한다. */
    public ApprovalStart startApproval(UUID memberId, String orderNumber) {
        Order order = findOrderForUpdate(memberId, orderNumber);
        Instant now = orderRepository.databaseTime();
        expireIfDue(order, now);
        boolean started = order.getStatus() == Order.Status.PENDING;
        if (started) {
            order.startApproval(now, now.plus(APPROVAL_RESULT_LIMIT));
            orderEventOutbox.recordPaymentStarted(order, findItems(order), now);
        }
        return new ApprovalStart(
                order.getId(),
                order.getStatus(),
                order.paymentAmount(),
                order.getProcessingExpiresAt(),
                started);
    }

    /** 승인을 확인한 호출자가 사용한다. 결과 확인 기한이 지났으면 구매를 확정하지 않고 EXPIRED를 반환한다. */
    public Order.Status confirmApproval(long orderId) {
        Order order = findOrderForUpdate(orderId);
        Instant now = orderRepository.databaseTime();
        expireIfDue(order, now);
        if (order.getStatus() != Order.Status.EXPIRED && order.pay(now)) {
            completePurchase(order, now);
        }
        return order.getStatus();
    }

    /**
     * 결제되지 않은 것이 확실할 때만 호출한다. 다른 시도의 늦은 응답이면 현재 상태를 바꾸지 않는다.
     *
     * @param reason 고객에게 보여 줄 거절 사유. Payment가 사유를 주지 않았으면 null이다.
     */
    public Order.Status declineApproval(long orderId, Instant resultDeadline, String reason) {
        Order order = findOrderForUpdate(orderId);
        boolean currentAttempt =
                order.getStatus() == Order.Status.PROCESSING
                        && order.getProcessingExpiresAt().equals(resultDeadline);
        if (currentAttempt) {
            Instant now = orderRepository.databaseTime();
            order.declineApproval(now);
            List<OrderItem> orderItems = findItems(order);
            orderEventOutbox.recordPaymentDeclined(order, orderItems, reason, now);
            if (order.getStatus() == Order.Status.EXPIRED) {
                cancelItems(order, orderItems, now);
            }
        }
        return order.getStatus();
    }

    public void processDeadline(long orderId) {
        expireIfDue(findOrderForUpdate(orderId), orderRepository.databaseTime());
    }

    private void expireIfDue(Order order, Instant now) {
        boolean approvalRequested = order.getStatus() == Order.Status.PROCESSING;
        if (!order.expireIfDue(now)) {
            return;
        }
        List<OrderItem> orderItems = findItems(order);
        orderEventOutbox.recordExpired(order, orderItems, now);
        cancelItems(order, orderItems, now);
        // 응답만 유실되고 결제됐을 수 있으므로 실제 결제 여부 확인과 환불을 Payment에 맡긴다.
        if (approvalRequested) {
            paymentCompensationOutbox.record(order, sellerAmounts(order, orderItems), now);
        }
    }

    private void cancelItems(Order order, List<OrderItem> orderItems, Instant now) {
        // 품목을 취소하면 쿠폰 연결이 지워지므로 예약을 먼저 해제한다.
        orderReservationService.release(order.getMemberId(), orderItems);
        orderItems.forEach(item -> item.cancel(now));
    }

    private void completePurchase(Order order, Instant now) {
        List<OrderItem> orderItems = findItems(order);
        if (order.isCartOrder()) {
            cartService.removeItems(
                    order.getMemberId(), orderItems.stream().map(OrderItem::getSkuId).toList());
        }
        orderReservationService.confirm(order.getMemberId(), orderItems);
        orderItems.forEach(item -> item.markPaid(now));
        orderEventOutbox.recordPaid(order, orderItems, now);
    }

    private int sellerCount(List<OrderItem> orderItems) {
        return (int)
                skuService
                        .getSellerIds(orderItems.stream().map(OrderItem::getSkuId).toList())
                        .values()
                        .stream()
                        .distinct()
                        .count();
    }

    /** 판매자마다 같은 배송비를 더해, 판매자별 합이 결제 금액과 같게 한다. */
    private List<SellerAmount> sellerAmounts(Order order, List<OrderItem> orderItems) {
        Map<Long, UUID> sellerIdsBySkuId =
                skuService.getSellerIds(orderItems.stream().map(OrderItem::getSkuId).toList());
        Map<UUID, Long> amountsBySellerId = new TreeMap<>();
        for (OrderItem item : orderItems) {
            amountsBySellerId.merge(
                    sellerIdsBySkuId.get(item.getSkuId()), item.paymentAmount(), Math::addExact);
        }
        long shippingFeePerSeller = order.getShippingFee() / amountsBySellerId.size();
        return amountsBySellerId.entrySet().stream()
                .map(
                        entry ->
                                new SellerAmount(
                                        entry.getKey(),
                                        Math.addExact(entry.getValue(), shippingFeePerSeller)))
                // Payment는 판매자별 금액을 1원 이상만 받는다.
                .filter(sellerAmount -> sellerAmount.amount() > 0)
                .toList();
    }

    private List<OrderItem> findItems(Order order) {
        return orderItemRepository.findByOrderIdOrderBySkuId(order.getId());
    }

    private Order findOrderForUpdate(long orderId) {
        return orderRepository
                .findLockedById(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    private Order findOrderForUpdate(UUID memberId, String orderNumber) {
        return orderRepository
                .findLockedByMemberIdAndOrderNumber(memberId, orderNumber)
                .orElseThrow(() -> new OrderNotFoundException(orderNumber));
    }
}
