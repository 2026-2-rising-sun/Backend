package com.shoppinglive.commercecore.refund.service;

import com.shoppinglive.commercecore.order.dto.OrderView;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.service.OrderQueryService;
import com.shoppinglive.commercecore.refund.dto.RefundQuantities;
import com.shoppinglive.commercecore.refund.dto.RefundView;
import com.shoppinglive.commercecore.refund.entity.RefundItem;
import com.shoppinglive.commercecore.refund.entity.RefundRequest;
import com.shoppinglive.commercecore.refund.repository.RefundItemRepository;
import com.shoppinglive.commercecore.refund.repository.RefundRequestRepository;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class RefundQueryService {
    private final OrderQueryService orderQueryService;
    private final RefundRequestRepository refundRequestRepository;
    private final RefundItemRepository refundItemRepository;

    /** 전달한 모든 주문 품목의 환불 수량을 품목 ID별로 반환한다. 결제하지 않은 주문의 품목은 모두 0이다. */
    public Map<Long, RefundQuantities> findQuantities(List<OrderView> orders) {
        List<Long> paidItemIds =
                orders.stream()
                        .filter(order -> order.status() == Order.Status.PAID)
                        .flatMap(order -> order.items().stream())
                        .map(OrderView.Item::id)
                        .toList();
        Map<Long, RefundItemRepository.ItemQuantities> sumsByItemId =
                refundItemRepository.sumQuantities(paidItemIds).stream()
                        .collect(
                                Collectors.toMap(
                                        RefundItemRepository.ItemQuantities::getOrderItemId,
                                        Function.identity()));
        Instant now = refundRequestRepository.databaseTime();
        Map<Long, RefundQuantities> quantitiesByItemId = new HashMap<>();
        for (OrderView order : orders) {
            boolean paid = order.status() == Order.Status.PAID;
            boolean refundOpen = paid && RefundService.isWithinRefundPeriod(order.paidAt(), now);
            for (OrderView.Item item : order.items()) {
                RefundItemRepository.ItemQuantities sums = sumsByItemId.get(item.id());
                long refunded = sums == null ? 0 : sums.getRefunded();
                long refundedOrPending = sums == null ? 0 : sums.getRefundedOrPending();
                quantitiesByItemId.put(
                        item.id(),
                        new RefundQuantities(
                                Math.toIntExact(refunded),
                                refundOpen
                                        ? Math.toIntExact(item.quantity() - refundedOrPending)
                                        : 0));
            }
        }
        return quantitiesByItemId;
    }

    /** 최근 신청부터 반환한다. */
    public List<RefundView> listRefunds(UUID memberId, String orderNumber) {
        OrderView order = orderQueryService.getOrder(memberId, orderNumber);
        Map<Long, List<RefundItem>> itemsByRequestId =
                refundItemRepository
                        .findByIdOrderItemIdInOrderByIdOrderItemIdAsc(
                                order.items().stream().map(OrderView.Item::id).toList())
                        .stream()
                        .collect(Collectors.groupingBy(item -> item.getId().getRefundRequestId()));
        return refundRequestRepository.findAllById(itemsByRequestId.keySet()).stream()
                .sorted(Comparator.comparingLong(RefundRequest::getId).reversed())
                .map(request -> RefundView.from(request, itemsByRequestId.get(request.getId())))
                .toList();
    }
}
