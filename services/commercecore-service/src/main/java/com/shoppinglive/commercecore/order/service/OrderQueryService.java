package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.dto.OrderView;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.exception.OrderNotFoundException;
import com.shoppinglive.commercecore.order.repository.OrderItemRepository;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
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
}
