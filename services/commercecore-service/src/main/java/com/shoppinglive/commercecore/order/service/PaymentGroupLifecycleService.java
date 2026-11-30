package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.coupon.service.CouponReservationService;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderStatus;
import com.shoppinglive.commercecore.order.entity.PaymentGroup;
import com.shoppinglive.commercecore.order.event.PaymentGroupEventPublisher;
import com.shoppinglive.commercecore.order.repository.OrderJpaRepository;
import com.shoppinglive.commercecore.order.repository.PaymentGroupRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class PaymentGroupLifecycleService {
    private final OrderSheetLifecycleService localOrders;
    private final PaymentGroupRepository groups;
    private final OrderJpaRepository orders;
    private final SkuService skus;
    private final PurchaseGuard guard;
    private final TransactionTemplate tx;
    private final CouponReservationService couponReservations;
    private final PaymentGroupEventPublisher notificationEvents;
    @PersistenceContext private EntityManager entityManager;

    PaymentGroupLifecycleService(
            PaymentGroupRepository groups,
            OrderSheetLifecycleService localOrders,
            OrderJpaRepository orders,
            SkuService skus,
            PurchaseGuard guard,
            TransactionTemplate tx,
            CouponReservationService couponReservations,
            PaymentGroupEventPublisher notificationEvents) {
        this.groups = groups;
        this.localOrders = localOrders;
        this.orders = orders;
        this.skus = skus;
        this.guard = guard;
        this.tx = tx;
        this.couponReservations = couponReservations;
        this.notificationEvents = notificationEvents;
    }

    void cancel(String member, String number) {
        PaymentGroup found = owned(member, number);
        guard.ensureMemberLockRow(member);
        tx.executeWithoutResult(
                t -> {
                    guard.lock(member);
                    PaymentGroup group = lockedGroup(found.getId());
                    if (group.getStatus() == OrderStatus.CANCELLED) {
                        return;
                    }
                    if (group.getStatus() != OrderStatus.PENDING_PAYMENT) {
                        throw conflict("결제 전 주문만 취소할 수 있습니다.");
                    }
                    cancelLockedGroup(group);
                });
    }

    boolean processPaymentDeadlineIfDue(Long groupId) {
        return localOrders.processPaymentDeadlineIfDue(groupId);
    }

    private PaymentGroup lockedGroup(Long id) {
        PaymentGroup g = groups.lockById(id).orElseThrow();
        entityManager.refresh(g);
        return g;
    }

    private void cancelLockedGroup(PaymentGroup group) {
        List<Order> items =
                orders.findByPaymentGroupIdOrderByIdAsc(group.getId()).stream()
                        .sorted(Comparator.comparing(Order::getTradeSkuId))
                        .toList();
        for (Order item : items) {
            if (orders.cancelOrder(item.getId()) != 1) {
                throw new IllegalStateException("결제 묶음 종료 상태가 일치하지 않습니다.");
            }
            skus.release(item.getTradeSkuId(), item.getQuantity());
        }
        couponReservations.release(group.getMemberId(), group.getCouponId());
        group.transition(OrderStatus.CANCELLED);
        groups.saveAndFlush(group);
        notificationEvents.publish(
                "OrderCancelled",
                group.getId(),
                Map.of("cancelledAmount", group.getPayableAmount()));
    }

    private PaymentGroup owned(String member, String number) {
        return groups.findByGroupNumberAndMemberId(number, member)
                .filter(g -> g.usesLegacyExecution())
                .orElseThrow(() -> error(ErrorCode.NOT_FOUND, "주문 묶음을 찾을 수 없습니다."));
    }

    private static BusinessException conflict(String message) {
        return error(ErrorCode.CONFLICT, message);
    }

    private static BusinessException error(ErrorCode code, String message) {
        return new BusinessException(code, message);
    }
}
