package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.dto.OrderRefund;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.order.event.OrderEventOutbox;
import com.shoppinglive.commercecore.order.exception.OrderNotFoundException;
import com.shoppinglive.commercecore.order.repository.OrderItemRepository;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class OrderRefundService {
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderEventOutbox orderEventOutbox;

    public record Item(
            long id,
            long skuId,
            int quantity,
            long unitPrice,
            long discountAmount,
            String memberCouponId,
            boolean refundable) {}

    public List<Item> lockItems(UUID memberId, String orderNumber, List<Long> itemIds) {
        return orderItemRepository.lockPaidOrderItems(memberId, orderNumber, itemIds).stream()
                .map(OrderRefundService::toItem)
                .toList();
    }

    private static Item toItem(OrderItem item) {
        return new Item(
                item.getId(),
                item.getSkuId(),
                item.getQuantity(),
                item.getUnitPrice(),
                item.getDiscountAmount(),
                item.getMemberCouponId(),
                item.getStatus() == OrderItem.Status.PAID
                        || item.getStatus() == OrderItem.Status.PARTIALLY_REFUNDED);
    }

    /** paidAt은 결제가 확정된 시각이며 결제되지 않은 주문이면 null이다. */
    public record LockedOrder(long id, Instant paidAt, long shippingFee) {}

    /** 주문 행을 잠근다. 환불 접수는 주문 → 품목 순서로 잠가 같은 판매자의 동시 환불이 서로를 보게 한다. */
    public LockedOrder lockOrder(UUID memberId, String orderNumber) {
        Order order =
                orderRepository
                        .findLockedByMemberIdAndOrderNumber(memberId, orderNumber)
                        .orElseThrow(() -> new OrderNotFoundException(orderNumber));
        return new LockedOrder(order.getId(), order.getPaidAt(), order.getShippingFee());
    }

    /** 주문의 모든 품목. 주문을 잠근 호출자만 쓴다. */
    public List<Item> findItems(long orderId) {
        return orderItemRepository.findByOrderIdOrderBySkuId(orderId).stream()
                .map(OrderRefundService::toItem)
                .toList();
    }

    /** 환불 결과를 최초 반영하는 트랜잭션이 {@link #recordRefund}로 쿠폰 연결을 지우기 전에 호출한다. */
    public void recordRefundEvent(UUID memberId, String orderNumber, OrderRefund refund) {
        Order order = findOrder(memberId, orderNumber);
        orderEventOutbox.recordRefunded(
                order, orderItemRepository.findByOrderIdOrderBySkuId(order.getId()), refund);
    }

    /** 환불 결과를 최초 반영하는 트랜잭션이 품목 잠금과 쿠폰 복원 후 호출한다. */
    public void recordRefund(long itemId, int successfulQuantity) {
        orderItemRepository
                .findLockedById(itemId)
                .orElseThrow()
                .recordRefund(successfulQuantity, Instant.now());
    }

    private Order findOrder(UUID memberId, String orderNumber) {
        return orderRepository
                .findByMemberIdAndOrderNumber(memberId, orderNumber)
                .orElseThrow(() -> new OrderNotFoundException(orderNumber));
    }
}
