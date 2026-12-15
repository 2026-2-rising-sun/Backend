package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.cart.service.CartService;
import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderItem;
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

    private final OrderRepository orders;
    private final OrderItemRepository items;
    private final SkuService skus;
    private final CouponRedemptionService coupons;
    private final CartService carts;

    public Order.Status startApproval(long orderId) {
        Order order = findOrderForUpdate(orderId);
        Instant now = orders.databaseTime();
        if (applyDeadlineIfDue(order, now)) {
            return order.getStatus();
        }
        order.startApproval(now, now.plus(APPROVAL_RESULT_LIMIT));
        return order.getStatus();
    }

    /** 승인 사실을 확인한 호출자가 사용한다. 늦은 승인은 예약을 유지하고 보상 대기로 돌린다. */
    public Order.Status confirmApproval(long orderId) {
        Order order = findOrderForUpdate(orderId);
        Instant now = orders.databaseTime();
        applyDeadlineIfDue(order, now);
        if (order.getStatus() == Order.Status.COMPENSATION_PENDING
                || order.getStatus() == Order.Status.EXPIRED) {
            return order.getStatus();
        }
        if (order.pay(now)) {
            completePurchase(order, now);
        }
        return order.getStatus();
    }

    public void processDeadline(long orderId) {
        Order order = findOrderForUpdate(orderId);
        applyDeadlineIfDue(order, orders.databaseTime());
    }

    /** 미승인 확정 또는 늦은 승인 취소 완료를 확인한 뒤에만 예약을 해제한다. */
    public void completeCompensation(long orderId) {
        Order order = findOrderForUpdate(orderId);
        Instant now = orders.databaseTime();
        if (order.finishCompensation(now)) {
            releaseReservations(order, now);
        }
    }

    private boolean applyDeadlineIfDue(Order order, Instant now) {
        if (!order.expireIfDue(now)) {
            return false;
        }
        if (order.getStatus() == Order.Status.EXPIRED) {
            releaseReservations(order, now);
        }
        return true;
    }

    private void completePurchase(Order order, Instant now) {
        List<OrderItem> orderItems = items.findByOrderIdOrderBySkuId(order.getId());
        if (order.isCartOrder()) {
            carts.removeItems(
                    order.getMemberId(), orderItems.stream().map(OrderItem::getSkuId).toList());
        }
        for (OrderItem item : orderItems) {
            skus.consume(item.getSkuId(), item.getQuantity());
            item.markPaid(now);
        }
        coupons.confirmUse(order.getMemberId(), linkedCouponIds(orderItems));
    }

    private void releaseReservations(Order order, Instant now) {
        List<OrderItem> orderItems = items.findByOrderIdOrderBySkuId(order.getId());
        // 품목을 취소하면 쿠폰 연결이 지워지므로 해제할 쿠폰을 먼저 모은다.
        List<String> memberCouponIds = linkedCouponIds(orderItems);
        for (OrderItem item : orderItems) {
            skus.release(item.getSkuId(), item.getQuantity());
            item.cancel(now);
        }
        coupons.release(order.getMemberId(), memberCouponIds);
    }

    private List<String> linkedCouponIds(List<OrderItem> orderItems) {
        return orderItems.stream()
                .map(OrderItem::getMemberCouponId)
                .filter(Objects::nonNull)
                .toList();
    }

    private Order findOrderForUpdate(long orderId) {
        return orders.findLockedById(orderId).orElseThrow();
    }
}
