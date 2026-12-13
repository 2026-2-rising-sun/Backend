package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.cart.service.CartOrderService;
import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.entity.*;
import com.shoppinglive.commercecore.order.repository.*;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class OrderPaymentService {
    private final OrderRepository orders;
    private final OrderItemRepository items;
    private final SkuService skus;
    private final CouponRedemptionService coupons;
    private final CartOrderService carts;

    public Order.Status startApproval(long orderId) {
        var order = locked(orderId);
        Instant now = orders.databaseTime();
        if (processDeadline(order, now)) {
            return order.getStatus();
        }
        order.startApproval(now, now.plusSeconds(600));
        return order.getStatus();
    }

    /** 승인 사실을 확인한 호출자가 사용한다. 늦은 승인은 예약을 유지하고 보상 대기로 돌린다. */
    public Order.Status confirmApproval(long orderId) {
        var order = locked(orderId);
        Instant now = orders.databaseTime();
        processDeadline(order, now);
        if (order.getStatus() == Order.Status.COMPENSATION_PENDING
                || order.getStatus() == Order.Status.EXPIRED) {
            return order.getStatus();
        }
        if (order.pay(now)) {
            var lines = items.findByOrderIdOrderBySkuId(orderId);
            if (order.isCartOrder()) {
                carts.removePurchasedSkus(
                        order.getMemberId(), lines.stream().map(OrderItem::getSkuId).toList());
            }
            for (var item : lines) {
                skus.consume(item.getSkuId(), item.getQuantity());
                item.markPaid(now);
            }
            coupons.confirmUse(order.getMemberId(), couponIds(lines));
        }
        return order.getStatus();
    }

    public void cancelBeforePayment(String memberId, long orderId) {
        var order = locked(orderId);
        if (!order.getMemberId().equals(memberId)) {
            throw new NoSuchElementException("회원의 주문을 찾을 수 없습니다.");
        }
        Instant now = orders.databaseTime();
        processDeadline(order, now);
        if (order.getStatus() != Order.Status.EXPIRED && order.cancel(now)) {
            release(order, now);
        }
    }

    public void processDeadline(long orderId) {
        processDeadline(locked(orderId), orders.databaseTime());
    }

    /** 미승인 확정 또는 늦은 승인 취소 완료를 확인한 뒤에만 예약을 해제한다. */
    public void completeCompensation(long orderId) {
        var order = locked(orderId);
        Instant now = orders.databaseTime();
        if (order.finishCompensation(now)) {
            release(order, now);
        }
    }

    private boolean processDeadline(Order order, Instant now) {
        if (!order.expireIfDue(now)) {
            return false;
        }
        if (order.getStatus() == Order.Status.EXPIRED) {
            release(order, now);
        }
        return true;
    }

    private void release(Order order, Instant now) {
        var lines = items.findByOrderIdOrderBySkuId(order.getId());
        var ids = couponIds(lines);
        for (var item : lines) {
            skus.release(item.getSkuId(), item.getQuantity());
            item.cancel(now);
        }
        coupons.release(order.getMemberId(), ids);
    }

    private List<String> couponIds(List<OrderItem> lines) {
        return lines.stream().map(OrderItem::getMemberCouponId).filter(Objects::nonNull).toList();
    }

    private Order locked(long orderId) {
        return orders.findLockedById(orderId).orElseThrow();
    }
}
