package com.shoppinglive.commercecore.order.event;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.dto.OrderRefund;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.sku.dto.SkuOwner;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.outbox.EventOutbox;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 주문에 일어난 일을 상태 변경과 같은 트랜잭션에 저장한다.
 *
 * <p>품목을 취소하거나 전액 환불하면 쿠폰 연결이 지워지므로, 주문 상태를 바꾼 뒤 품목을 바꾸기 전에 호출한다.
 */
@Component
@RequiredArgsConstructor
public class OrderEventOutbox {
    private static final String TOPIC = "commerce.orders.v1";

    private final EventOutbox eventOutbox;
    private final SkuService skuService;
    private final CouponRedemptionService couponRedemptionService;

    public void recordPaymentStarted(Order order, List<OrderItem> orderItems, Instant now) {
        record("OrderPaymentStarted", order, now, snapshot(order, orderItems));
    }

    public void recordPaid(Order order, List<OrderItem> orderItems, Instant now) {
        record(
                "OrderPaid",
                order,
                now,
                new PaidOrder(snapshot(order, orderItems), order.getPaidAt()));
    }

    /** 거절과 동시에 만료된 주문도 이 이벤트만 저장한다. 만료 이벤트까지 저장하면 고객에게 알림이 두 번 간다. */
    public void recordPaymentDeclined(
            Order order, List<OrderItem> orderItems, String reason, Instant now) {
        record(
                "OrderPaymentDeclined",
                order,
                now,
                new DeclinedOrder(
                        snapshot(order, orderItems),
                        reason,
                        order.getStatus() == Order.Status.PENDING,
                        order.getExpiresAt()));
    }

    public void recordExpired(Order order, List<OrderItem> orderItems, Instant now) {
        record("OrderExpired", order, now, snapshot(order, orderItems));
    }

    /** 고객 환불이 성공했을 때만 저장한다. 주문 만료 뒤의 결제 보상은 구매자가 요청한 환불이 아니다. */
    public void recordRefunded(Order order, List<OrderItem> orderItems, OrderRefund refund) {
        record(
                "OrderRefunded",
                order,
                refund.completedAt(),
                new RefundedOrder(snapshot(order, orderItems), refund));
    }

    private void record(String eventType, Order order, Instant now, Object payload) {
        eventOutbox.storeEvent(
                TOPIC,
                EventEnvelope.create(
                        eventType,
                        1,
                        "commercecore-service",
                        "order:" + order.getId(),
                        now,
                        payload));
    }

    private OrderSnapshot snapshot(Order order, List<OrderItem> orderItems) {
        Map<Long, SkuOwner> ownersBySkuId =
                skuService.getOwners(orderItems.stream().map(OrderItem::getSkuId).toList());
        List<String> memberCouponIds =
                orderItems.stream()
                        .map(OrderItem::getMemberCouponId)
                        .filter(Objects::nonNull)
                        .toList();
        Map<String, String> couponIdsByMemberCouponId =
                memberCouponIds.isEmpty()
                        ? Map.of()
                        : couponRedemptionService.getCouponIds(memberCouponIds);
        return new OrderSnapshot(
                order.getId(),
                order.getOrderNumber(),
                order.getMemberId(),
                order.getStatus(),
                new Amounts(
                        order.getTotalAmount(),
                        order.getDiscountAmount(),
                        order.getShippingFee(),
                        order.paymentAmount()),
                orderItems.stream()
                        .map(
                                item ->
                                        Item.of(
                                                item,
                                                ownersBySkuId.get(item.getSkuId()),
                                                couponIdsByMemberCouponId))
                        .toList());
    }

    private record PaidOrder(@JsonUnwrapped OrderSnapshot order, Instant paidAt) {}

    private record DeclinedOrder(
            @JsonUnwrapped OrderSnapshot order,
            String reason,
            boolean retryable,
            Instant expiresAt) {}

    private record RefundedOrder(@JsonUnwrapped OrderSnapshot order, OrderRefund refund) {}

    private record OrderSnapshot(
            long orderId,
            String orderNumber,
            UUID memberId,
            Order.Status status,
            Amounts amounts,
            List<Item> items) {}

    private record Amounts(long total, long discount, long shipping, long paid) {}

    private record Item(
            long orderItemId,
            long skuId,
            long productId,
            UUID sellerId,
            String productName,
            String optionName,
            int quantity,
            long unitPrice,
            long discountAmount,
            String couponId,
            String memberCouponId) {
        static Item of(
                OrderItem item, SkuOwner owner, Map<String, String> couponIdsByMemberCouponId) {
            String memberCouponId = item.getMemberCouponId();
            return new Item(
                    item.getId(),
                    item.getSkuId(),
                    owner.productId(),
                    owner.sellerId(),
                    item.getProductName(),
                    item.getOptionName(),
                    item.getQuantity(),
                    item.getUnitPrice(),
                    item.getDiscountAmount(),
                    memberCouponId == null ? null : couponIdsByMemberCouponId.get(memberCouponId),
                    memberCouponId);
        }
    }
}
