package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.order.repository.OrderItemRepository;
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

    /** 환불 결과를 최초 반영하는 트랜잭션이 품목 잠금과 쿠폰 복원 후 호출한다. */
    public void recordRefund(long itemId, int successfulQuantity) {
        orderItemRepository
                .findLockedById(itemId)
                .orElseThrow()
                .recordRefund(successfulQuantity, Instant.now());
    }
}
