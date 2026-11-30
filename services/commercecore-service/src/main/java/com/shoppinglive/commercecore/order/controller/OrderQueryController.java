package com.shoppinglive.commercecore.order.controller;

import com.shoppinglive.commercecore.order.dto.OrderResponse;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.service.OrderService;
import com.shoppinglive.common.security.AuthenticatedUser;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 주문 REST 컨트롤러. 회원 본인 대상 조회·취소 API.
 *
 * <p>컨트롤러 경로는 {@code /v1/...} 로 시작. Infra Ingress 가 {@code /api/commercecore/} prefix 를 벗김.
 */
@RestController
@RequestMapping("/v1/orders")
public class OrderQueryController {

    private final OrderService orderService;

    public OrderQueryController(OrderService orderService) {
        this.orderService = orderService;
    }

    @GetMapping
    public OrderHistoryResponse history(
            @AuthenticationPrincipal AuthenticatedUser member,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var result = orderService.history(member.memberId(), page, size);
        return new OrderHistoryResponse(
                result.map(OrderResponse::from).getContent(),
                page,
                size,
                result.getTotalElements(),
                result.getTotalPages());
    }

    public record OrderHistoryResponse(
            List<OrderResponse> items, int page, int size, long totalElements, int totalPages) {}

    /** 주문 상세를 조회한다 (주문 3). */
    @GetMapping("/{orderNumber}")
    public OrderResponse getOrder(
            @PathVariable String orderNumber, @AuthenticationPrincipal AuthenticatedUser member) {
        Order order = orderService.loadOrderAfterDeadlineCheck(orderNumber, member.memberId());
        return OrderResponse.from(order);
    }

    /**
     * 결제 대기 중인 주문을 취소하고 예약 재고를 복구한다.
     *
     * <p>단일 항목으로 만든 기존 결제 묶음은 취소를 재요청해도 204를 반환한다. 묶음이 없는 이전 주문은 이미 취소됐으면 409를 반환한다.
     */
    @PostMapping("/{orderNumber}/cancel")
    public ResponseEntity<Void> cancelOrder(
            @PathVariable String orderNumber, @AuthenticationPrincipal AuthenticatedUser member) {
        orderService.cancelBeforePayment(orderNumber, member.memberId());
        return ResponseEntity.noContent().build();
    }
}
