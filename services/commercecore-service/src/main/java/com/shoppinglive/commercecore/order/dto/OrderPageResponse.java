package com.shoppinglive.commercecore.order.dto;

import java.util.List;
import org.springframework.data.domain.Page;

public record OrderPageResponse(
        List<OrderResponse> items, int page, int size, long totalElements, int totalPages) {
    public static OrderPageResponse from(Page<OrderDetail> orders) {
        return new OrderPageResponse(
                orders.getContent().stream().map(OrderResponse::from).toList(),
                orders.getNumber(),
                orders.getSize(),
                orders.getTotalElements(),
                orders.getTotalPages());
    }
}
