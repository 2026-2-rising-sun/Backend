package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.dto.OrderView;
import com.shoppinglive.commercecore.order.repository.OrderItemRepository;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OrderQueryService {
    private final OrderRepository orders;
    private final OrderItemRepository items;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OrderView getOrder(String memberId, String orderNumber) {
        var order = orders.findByMemberIdAndOrderNumber(memberId, orderNumber).orElseThrow();
        return OrderView.from(order, items.findByOrderIdOrderBySkuId(order.getId()));
    }
}
