package com.shoppinglive.commercecore.order.controller;

import com.shoppinglive.commercecore.order.dto.ApproveOrderRequest;
import com.shoppinglive.commercecore.order.dto.ChangeOrderItemsRequest;
import com.shoppinglive.commercecore.order.dto.CheckoutRequest;
import com.shoppinglive.commercecore.order.dto.CreateOrderCommand;
import com.shoppinglive.commercecore.order.dto.CreateOrderRequest;
import com.shoppinglive.commercecore.order.dto.OrderApproval;
import com.shoppinglive.commercecore.order.dto.OrderCheckout;
import com.shoppinglive.commercecore.order.dto.OrderItemRequest;
import com.shoppinglive.commercecore.order.dto.OrderPageResponse;
import com.shoppinglive.commercecore.order.dto.OrderResponse;
import com.shoppinglive.commercecore.order.dto.OrderView;
import com.shoppinglive.commercecore.order.service.OrderCheckoutService;
import com.shoppinglive.commercecore.order.service.OrderDetailService;
import com.shoppinglive.commercecore.order.service.OrderService;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/orders")
@RequiredArgsConstructor
public class OrderController {
    private final OrderService orderService;
    private final OrderDetailService orderDetailService;
    private final OrderCheckoutService orderCheckoutService;

    @PostMapping
    public ApiResponse<OrderResponse> create(
            @AuthenticationPrincipal AuthenticatedUser member,
            @RequestHeader("X-Idempotency-Key") @NotBlank @Size(max = 128) String requestKey,
            @Valid @RequestBody CreateOrderRequest request) {
        return respond(
                orderService.createOrder(
                        new CreateOrderCommand(
                                memberId(member),
                                requestKey,
                                request.cartOrder(),
                                commandItems(request.items()))));
    }

    @GetMapping
    public ApiResponse<OrderPageResponse> list(
            @AuthenticationPrincipal AuthenticatedUser member,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1_000_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return ApiResponse.ok(
                OrderPageResponse.from(
                        orderDetailService.listOrderDetails(memberId(member), page, size)));
    }

    @GetMapping("/{orderNumber}")
    public ApiResponse<OrderResponse> get(
            @AuthenticationPrincipal AuthenticatedUser member, @PathVariable String orderNumber) {
        return ApiResponse.ok(
                OrderResponse.from(
                        orderDetailService.getOrderDetail(memberId(member), orderNumber)));
    }

    /** 결제 대기 주문을 바꾸면 주문번호가 새로 발급되므로 이후 요청에는 응답의 주문번호를 사용해야 한다. */
    @PutMapping("/{orderNumber}/items")
    public ApiResponse<OrderResponse> changeItems(
            @AuthenticationPrincipal AuthenticatedUser member,
            @PathVariable String orderNumber,
            @Valid @RequestBody ChangeOrderItemsRequest request) {
        return respond(
                orderService.changeItems(
                        memberId(member), orderNumber, commandItems(request.items())));
    }

    @PostMapping("/{orderNumber}/checkout")
    public ApiResponse<OrderCheckout> checkout(
            @AuthenticationPrincipal AuthenticatedUser member,
            @PathVariable String orderNumber,
            @Valid @RequestBody CheckoutRequest request) {
        return ApiResponse.ok(
                orderCheckoutService.checkout(memberId(member), orderNumber, request.amount()));
    }

    @PostMapping("/{orderNumber}/approval")
    public ApiResponse<OrderApproval> approve(
            @AuthenticationPrincipal AuthenticatedUser member,
            @PathVariable String orderNumber,
            @Valid @RequestBody ApproveOrderRequest request) {
        return ApiResponse.ok(
                orderCheckoutService.approve(
                        memberId(member), orderNumber, request.paymentKey(), request.pgOrderId()));
    }

    private ApiResponse<OrderResponse> respond(OrderView order) {
        return ApiResponse.ok(OrderResponse.from(orderDetailService.addDetails(order)));
    }

    private static List<CreateOrderCommand.Item> commandItems(List<OrderItemRequest> items) {
        return items.stream().map(OrderItemRequest::toCommandItem).toList();
    }

    private static UUID memberId(AuthenticatedUser member) {
        return UUID.fromString(member.memberId());
    }
}
