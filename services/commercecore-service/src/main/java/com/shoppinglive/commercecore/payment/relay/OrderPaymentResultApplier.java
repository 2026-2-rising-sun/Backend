package com.shoppinglive.commercecore.payment.relay;

import com.shoppinglive.commercecore.cart.service.CartSelectionPort;
import com.shoppinglive.commercecore.coupon.service.CouponReservationService;
import com.shoppinglive.commercecore.order.entity.*;
import com.shoppinglive.commercecore.order.event.PaymentGroupEventPublisher;
import com.shoppinglive.commercecore.order.repository.*;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.util.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** 호출자가 회원 guard와 주문 묶음을 잠근 트랜잭션에서만 결제 결과를 반영한다. */
@Slf4j
@Service
public class OrderPaymentResultApplier {
    private final OrderJpaRepository orders;
    private final PaymentGroupRepository groups;
    private final CartSelectionPort cart;
    private final SkuService skus;
    private final CouponReservationService coupons;
    private final PaymentGroupEventPublisher events;

    public OrderPaymentResultApplier(
            OrderJpaRepository orders,
            PaymentGroupRepository groups,
            CartSelectionPort cart,
            SkuService skus,
            CouponReservationService coupons,
            PaymentGroupEventPublisher events) {
        this.orders = orders;
        this.groups = groups;
        this.cart = cart;
        this.skus = skus;
        this.coupons = coupons;
        this.events = events;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void completeApprovedPayment(PaymentGroup group) {
        finishLocked(group, OrderStatus.PAID);
        events.publish(
                "PaymentSucceeded",
                group.getId(),
                Map.of("paymentId", group.getPaymentId(), "paidAmount", group.getPayableAmount()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void failOrderAfterPaymentCancellation(PaymentGroup group) {
        finishLocked(group, OrderStatus.FAILED);
        events.publish(
                "PaymentFailed",
                group.getId(),
                Map.of(
                        "paymentId", group.getPaymentId(),
                        "attemptedAmount", group.getPayableAmount(),
                        "failureCode", "REJECTED"));
    }

    /** 보상 대기 전환 중 예약이 맞지 않으면 보상 요청을 먼저 저장하고, 결과 수신 시 해제를 다시 시도한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseForCompensation(PaymentGroup group) {
        if (group.getStatus() != OrderStatus.COMPENSATION_PENDING)
            throw new IllegalStateException("보상 대기 주문만 예약을 해제할 수 있습니다.");
        if (!tryReleaseCompensationReservations(group)) {
            log.error("보상 대기 주문의 예약이 일치하지 않아 보상 완료 때 다시 해제합니다: paymentGroupId={}", group.getId());
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void completeCompensation(PaymentGroup group) {
        if (group.getStatus() != OrderStatus.COMPENSATION_PENDING)
            throw new IllegalStateException("시스템 보상을 종료할 진행 주문이 아닙니다.");
        if (!tryReleaseCompensationReservations(group))
            throw new IllegalStateException(
                    "보상 완료 주문의 예약을 해제할 수 없습니다: paymentGroupId=" + group.getId());
        finishLocked(group, OrderStatus.CANCELLED);
    }

    private boolean tryReleaseCompensationReservations(PaymentGroup group) {
        if (group.compensationReservationsReleased()) return true;
        var items = orders.findByPaymentGroupIdOrderByIdAsc(group.getId());

        // 같은 SKU의 주문 항목을 합산하고, 모든 SKU를 ID순으로 잠가 마지막 항목까지 해제할 수 있는지 확인한다.
        var quantityBySkuId = new TreeMap<Long, Long>();
        for (Order item : items) {
            quantityBySkuId.merge(item.getTradeSkuId(), item.getQuantity().longValue(), Long::sum);
        }
        for (var reservation : quantityBySkuId.entrySet()) {
            if (!skus.lockAndCheckReleaseQuantity(reservation.getKey(), reservation.getValue())) {
                return false;
            }
        }
        if (!coupons.tryRelease(group.getMemberId(), group.getCouponId())) return false;

        for (Order item : items) {
            skus.release(item.getTradeSkuId(), item.getQuantity());
        }
        group.recordCompensationReservationRelease();
        return true;
    }

    private void finishLocked(PaymentGroup group, OrderStatus next) {
        boolean paid = next == OrderStatus.PAID;
        var items = orders.findByPaymentGroupIdOrderByIdAsc(group.getId());
        var purchasedSkus =
                items.stream()
                        .filter(o -> o.getSourceCartItemId() != null)
                        .map(Order::getTradeSkuId)
                        .distinct()
                        .toList();
        if (paid && !purchasedSkus.isEmpty())
            cart.lockCartItemsBySkuIds(group.getMemberId(), purchasedSkus);
        for (var item :
                items.stream().sorted(Comparator.comparing(Order::getTradeSkuId)).toList()) {
            if (orders.transitionStatus(item.getId(), group.getStatus(), next) != 1)
                throw new IllegalStateException("승인 결과를 적용할 주문 항목 상태가 다릅니다.");
            if (paid) {
                skus.consume(item.getTradeSkuId(), item.getQuantity());
            } else if (next == OrderStatus.FAILED) {
                skus.release(item.getTradeSkuId(), item.getQuantity());
            }
        }
        if (paid && !purchasedSkus.isEmpty())
            cart.deleteCartItemsBySkuIds(group.getMemberId(), purchasedSkus);
        if (paid) coupons.confirmForOrder(group.getMemberId(), group.getCouponId(), group.getId());
        else if (next == OrderStatus.FAILED)
            coupons.release(group.getMemberId(), group.getCouponId());
        if (next == OrderStatus.FAILED) group.failOrderSheet();
        else group.transition(next);
        groups.saveAndFlush(group);
    }
}
