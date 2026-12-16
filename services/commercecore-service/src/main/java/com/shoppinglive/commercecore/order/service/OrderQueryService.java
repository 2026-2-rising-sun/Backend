package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.dto.OrderView;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.order.exception.OrderNotFoundException;
import com.shoppinglive.commercecore.order.repository.OrderItemRepository;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

@Service
@RequiredArgsConstructor
public class OrderQueryService {
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OrderView getOrder(UUID memberId, String orderNumber) {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");
        Order order =
                orderRepository
                        .findByMemberIdAndOrderNumber(memberId, orderNumber)
                        .orElseThrow(() -> new OrderNotFoundException(orderNumber));
        return OrderView.from(order, orderItemRepository.findByOrderIdOrderBySkuId(order.getId()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<OrderView> listOrders(UUID memberId, int page, int size) {
        Page<Order> orders = orderRepository.findOrderHistory(memberId, PageRequest.of(page, size));
        Map<Long, List<OrderItem>> itemsByOrderId =
                orderItemRepository
                        .findByOrderIdInOrderBySkuId(orders.map(Order::getId).getContent())
                        .stream()
                        .collect(Collectors.groupingBy(OrderItem::getOrderId));
        return orders.map(order -> OrderView.from(order, itemsByOrderId.get(order.getId())));
    }
}
