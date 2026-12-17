package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.order.exception.OrderNotFoundException;
import com.shoppinglive.commercecore.order.repository.OrderItemRepository;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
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
                .map(
                        item ->
                                new Item(
                                        item.getId(),
                                        item.getSkuId(),
                                        item.getQuantity(),
                                        item.getUnitPrice(),
                                        item.getDiscountAmount(),
                                        item.getMemberCouponId(),
                                        item.getStatus() == OrderItem.Status.PAID
                                                || item.getStatus()
                                                        == OrderItem.Status.PARTIALLY_REFUNDED))
                .toList();
    }

    /** 결제가 확정된 시각을 반환한다. 결제되지 않은 주문이면 비어 있다. */
    public Optional<Instant> findPaidAt(UUID memberId, String orderNumber) {
        Order order =
                orderRepository
                        .findByMemberIdAndOrderNumber(memberId, orderNumber)
                        .orElseThrow(() -> new OrderNotFoundException(orderNumber));
        return Optional.ofNullable(order.getPaidAt());
    }

    /** 환불 결과를 최초 반영하는 트랜잭션이 품목 잠금과 쿠폰 복원 후 호출한다. */
    public void recordRefund(long itemId, int successfulQuantity) {
        orderItemRepository
                .findLockedById(itemId)
                .orElseThrow()
                .recordRefund(successfulQuantity, Instant.now());
    }
}
