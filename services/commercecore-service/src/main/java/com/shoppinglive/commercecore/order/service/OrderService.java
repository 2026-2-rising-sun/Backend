package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.service.CartService;
import com.shoppinglive.commercecore.coupon.dto.CouponItemDiscount;
import com.shoppinglive.commercecore.coupon.dto.CouponItemSelection;
import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.client.catalog.CatalogProductVersionClient;
import com.shoppinglive.commercecore.order.dto.CreateOrderCommand;
import com.shoppinglive.commercecore.order.dto.OrderView;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.order.exception.CartQuantityChangedException;
import com.shoppinglive.commercecore.order.exception.OrderAmountChangedException;
import com.shoppinglive.commercecore.order.exception.ProductVersionNotFoundException;
import com.shoppinglive.commercecore.order.repository.OrderItemRepository;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OrderService {
    private static final Duration APPROVAL_START_LIMIT = Duration.ofMinutes(10);
    private static final int MAX_CART_ORDER_ITEMS = 100;

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final SkuService skuService;
    private final CartService cartService;
    private final CouponRedemptionService couponRedemptionService;
    private final ObjectProvider<CatalogProductVersionClient> catalogProductVersionClientProvider;

    @Transactional
    public OrderView createOrder(CreateOrderCommand command) {
        UUID memberId = command.memberId();
        String requestKey = command.requestKey();
        orderRepository.lockRequestKey(memberId.toString(), requestKey);
        Optional<Order> existingOrder =
                orderRepository.findByMemberIdAndRequestKey(memberId, requestKey);
        if (existingOrder.isPresent()) {
            Order order = existingOrder.get();
            return OrderView.from(
                    order, orderItemRepository.findByOrderIdOrderBySkuId(order.getId()));
        }

        validateItems(command);
        // 동시 주문의 SKU 잠금 순서를 맞춰 교착 위험을 줄인다.
        List<CreateOrderCommand.Item> requestedItems =
                command.items().stream()
                        .sorted(Comparator.comparingLong(CreateOrderCommand.Item::skuId))
                        .toList();
        validateProductVersions(requestedItems);
        if (command.cartOrder()) {
            validateCart(memberId, requestedItems);
        }

        Instant now = orderRepository.databaseTime();
        Order order =
                orderRepository.save(
                        Order.create(
                                memberId,
                                requestKey,
                                command.cartOrder(),
                                now,
                                now.plus(APPROVAL_START_LIMIT)));
        List<OrderItem> orderItems = reserveItems(order.getId(), requestedItems, now);
        reserveCoupons(memberId, requestedItems, orderItems);
        orderItems.forEach(order::include);
        validatePaymentAmount(order, command.expectedAmount());
        return OrderView.from(order, orderItems);
    }

    private void validatePaymentAmount(Order order, long expectedAmount) {
        long paymentAmount = order.getTotalAmount() - order.getDiscountAmount();
        if (paymentAmount != expectedAmount) {
            throw new OrderAmountChangedException();
        }
        // Payment는 1원 이상만 승인하므로 결제할 수 없는 주문이 재고와 쿠폰을 예약하지 않게 한다.
        if (paymentAmount <= 0) {
            throw new IllegalArgumentException("결제 금액은 1원 이상이어야 합니다.");
        }
    }

    private void validateItems(CreateOrderCommand command) {
        if (command.items() == null || command.items().isEmpty()) {
            throw new IllegalArgumentException("구매할 품목이 필요합니다.");
        }
        if (command.cartOrder() && command.items().size() > MAX_CART_ORDER_ITEMS) {
            throw new IllegalArgumentException("장바구니 주문은 최대 100개 SKU를 선택할 수 있습니다.");
        }
        Set<Long> selectedSkuIds = new HashSet<>();
        for (CreateOrderCommand.Item item : command.items()) {
            if (item == null
                    || item.skuId() <= 0
                    || item.productVersion() <= 0
                    || item.quantity() <= 0
                    || !selectedSkuIds.add(item.skuId())) {
                throw new IllegalArgumentException("구매 품목의 SKU·버전·수량을 확인해 주세요.");
            }
        }
    }

    private void validateProductVersions(List<CreateOrderCommand.Item> requestedItems) {
        CatalogProductVersionClient catalogProductVersionClient =
                catalogProductVersionClientProvider.getIfAvailable();
        if (catalogProductVersionClient == null) {
            throw new IllegalStateException("Catalog 상품 버전 조회가 구성되지 않았습니다.");
        }
        for (CreateOrderCommand.Item item : requestedItems) {
            long productId = skuService.getOrderProductId(item.skuId());
            if (!catalogProductVersionClient.exists(productId, item.productVersion())) {
                throw new ProductVersionNotFoundException(productId, item.productVersion());
            }
        }
    }

    private void validateCart(UUID memberId, List<CreateOrderCommand.Item> requestedItems) {
        Map<Long, Integer> cartQuantitiesBySkuId = new HashMap<>();
        cartService
                .listItems(memberId)
                .forEach(
                        cartItem ->
                                cartQuantitiesBySkuId.put(cartItem.skuId(), cartItem.quantity()));
        for (CreateOrderCommand.Item item : requestedItems) {
            Integer cartQuantity = cartQuantitiesBySkuId.get(item.skuId());
            if (cartQuantity == null) {
                throw new CartItemNotFoundException();
            }
            if (cartQuantity != item.quantity()) {
                throw new CartQuantityChangedException();
            }
        }
    }

    private List<OrderItem> reserveItems(
            long orderId, List<CreateOrderCommand.Item> requestedItems, Instant now) {
        List<OrderItem> orderItems = new ArrayList<>();
        for (CreateOrderCommand.Item item : requestedItems) {
            long unitPrice = skuService.reserveForOrder(item.skuId(), item.quantity());
            orderItems.add(
                    orderItemRepository.save(
                            OrderItem.create(
                                    orderId,
                                    item.skuId(),
                                    item.productVersion(),
                                    item.quantity(),
                                    unitPrice,
                                    now)));
        }
        return orderItems;
    }

    private void reserveCoupons(
            UUID memberId,
            List<CreateOrderCommand.Item> requestedItems,
            List<OrderItem> orderItems) {
        Map<Long, String> memberCouponIdsBySkuId = new HashMap<>();
        for (CreateOrderCommand.Item item : requestedItems) {
            if (item.memberCouponId() != null) {
                memberCouponIdsBySkuId.put(item.skuId(), item.memberCouponId());
            }
        }
        if (memberCouponIdsBySkuId.isEmpty()) {
            return;
        }

        Map<Long, OrderItem> discountedItemsById = new HashMap<>();
        List<CouponItemSelection> selections = new ArrayList<>();
        for (OrderItem item : orderItems) {
            String memberCouponId = memberCouponIdsBySkuId.get(item.getSkuId());
            if (memberCouponId != null) {
                discountedItemsById.put(item.getId(), item);
                selections.add(
                        new CouponItemSelection(
                                item.getId(),
                                item.getSkuId(),
                                item.getUnitPrice(),
                                item.getQuantity(),
                                memberCouponId));
            }
        }
        for (CouponItemDiscount discount : couponRedemptionService.reserve(memberId, selections)) {
            discountedItemsById
                    .get(discount.itemId())
                    .applyCoupon(discount.memberCouponId(), discount.discountAmount());
        }
    }
}
