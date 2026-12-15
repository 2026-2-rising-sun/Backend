package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.cart.service.CartService;
import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.order.exception.OrderNotFoundException;
import com.shoppinglive.commercecore.order.repository.OrderItemRepository;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class OrderPaymentService {
    private static final Duration APPROVAL_RESULT_LIMIT = Duration.ofMinutes(10);

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final SkuService skuService;
    private final CouponRedemptionService couponRedemptionService;
    private final CartService cartService;

    /** 기한이 지난 주문은 승인을 시작하지 않고 EXPIRED 또는 COMPENSATION_PENDING을 반환한다. */
    public Order.Status startApproval(long orderId) {
        Order order = findOrderForUpdate(orderId);
        Instant now = orderRepository.databaseTime();
        applyDeadlineIfDue(order, now);
        if (isClosedByDeadline(order)) {
            return order.getStatus();
        }
        order.startApproval(now, now.plus(APPROVAL_RESULT_LIMIT));
        return order.getStatus();
    }

    /**
     * 승인 사실을 확인한 호출자가 사용한다. PAID가 아니면 구매로 확정되지 않았으므로 승인을 취소해야 한다. COMPENSATION_PENDING은 예약을 유지하고,
     * EXPIRED는 이미 예약을 해제한 상태다.
     */
    public Order.Status confirmApproval(long orderId) {
        Order order = findOrderForUpdate(orderId);
        Instant now = orderRepository.databaseTime();
        applyDeadlineIfDue(order, now);
        if (isClosedByDeadline(order)) {
            return order.getStatus();
        }
        if (order.pay(now)) {
            completePurchase(order, now);
        }
        return order.getStatus();
    }

    public void processDeadline(long orderId) {
        Order order = findOrderForUpdate(orderId);
        applyDeadlineIfDue(order, orderRepository.databaseTime());
    }

    /** 미승인 확정 또는 늦은 승인 취소 완료를 확인한 뒤에만 예약을 해제한다. */
    public void completeCompensation(long orderId) {
        Order order = findOrderForUpdate(orderId);
        Instant now = orderRepository.databaseTime();
        if (order.finishCompensation(now)) {
            releaseReservations(order, now);
        }
    }

    private void applyDeadlineIfDue(Order order, Instant now) {
        if (order.expireIfDue(now) && order.getStatus() == Order.Status.EXPIRED) {
            releaseReservations(order, now);
        }
    }

    private boolean isClosedByDeadline(Order order) {
        return order.getStatus() == Order.Status.EXPIRED
                || order.getStatus() == Order.Status.COMPENSATION_PENDING;
    }

    private void completePurchase(Order order, Instant now) {
        List<OrderItem> orderItems = orderItemRepository.findByOrderIdOrderBySkuId(order.getId());
        if (order.isCartOrder()) {
            cartService.removeItems(
                    order.getMemberId(), orderItems.stream().map(OrderItem::getSkuId).toList());
        }
        for (OrderItem item : orderItems) {
            skuService.consume(item.getSkuId(), item.getQuantity());
            item.markPaid(now);
        }
        couponRedemptionService.confirmUse(order.getMemberId(), linkedCouponIds(orderItems));
    }

    private void releaseReservations(Order order, Instant now) {
        List<OrderItem> orderItems = orderItemRepository.findByOrderIdOrderBySkuId(order.getId());
        // 품목을 취소하면 쿠폰 연결이 지워지므로 해제할 쿠폰을 먼저 모은다.
        List<String> memberCouponIds = linkedCouponIds(orderItems);
        for (OrderItem item : orderItems) {
            skuService.release(item.getSkuId(), item.getQuantity());
            item.cancel(now);
        }
        couponRedemptionService.release(order.getMemberId(), memberCouponIds);
    }

    private List<String> linkedCouponIds(List<OrderItem> orderItems) {
        return orderItems.stream()
                .map(OrderItem::getMemberCouponId)
                .filter(Objects::nonNull)
                .toList();
    }

    private Order findOrderForUpdate(long orderId) {
        return orderRepository
                .findLockedById(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
    }
}
