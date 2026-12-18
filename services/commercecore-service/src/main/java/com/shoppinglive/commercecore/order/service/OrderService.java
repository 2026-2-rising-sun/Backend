package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.service.CartService;
import com.shoppinglive.commercecore.client.catalog.CatalogClient;
import com.shoppinglive.commercecore.client.catalog.CatalogRequestFailedException;
import com.shoppinglive.commercecore.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.client.catalog.ProductVersion;
import com.shoppinglive.commercecore.order.dto.CreateOrderCommand;
import com.shoppinglive.commercecore.order.dto.OrderView;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.order.exception.CartQuantityChangedException;
import com.shoppinglive.commercecore.order.exception.InvalidOrderException;
import com.shoppinglive.commercecore.order.exception.OrderNotFoundException;
import com.shoppinglive.commercecore.order.exception.ProductNotOrderableException;
import com.shoppinglive.commercecore.order.exception.ProductVersionNotFoundException;
import com.shoppinglive.commercecore.order.repository.OrderItemRepository;
import com.shoppinglive.commercecore.order.repository.OrderRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrderService {
    private static final int MAX_ORDER_ITEMS = 100;

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final SkuService skuService;
    private final CartService cartService;
    private final OrderReservationService orderReservationService;
    private final CatalogClient catalogClient;
    // Catalog 응답을 받은 뒤에 트랜잭션을 시작해야 하는 메서드에서 사용한다.
    private final TransactionTemplate transactionTemplate;

    /**
     * 재고와 쿠폰을 예약하지 않고 주문서만 저장한다. 같은 요청 키로 다시 부르면 기존 주문을 반환한다.
     *
     * @throws ProductNotOrderableException 숨김·삭제 등으로 지금 주문할 수 없는 상품이 있을 때
     * @throws CatalogRequestFailedException 상품 정보를 확인하지 못했을 때. 주문은 만들지 않는다.
     */
    @Transactional(propagation = Propagation.NEVER)
    public OrderView createOrder(CreateOrderCommand command) {
        // 이미 만든 주문은 Catalog 장애와 관계없이 반환한다.
        Optional<OrderView> existingOrder =
                transactionTemplate.execute(status -> findExistingOrder(command));
        if (existingOrder.isPresent()) {
            return existingOrder.get();
        }
        validateItems(command.items());
        Map<Long, ProductDisplay> productsBySkuId = findOrderableProducts(command.items());
        return transactionTemplate.execute(status -> saveNewOrder(command, productsBySkuId));
    }

    private OrderView saveNewOrder(
            CreateOrderCommand command, Map<Long, ProductDisplay> productsBySkuId) {
        UUID memberId = command.memberId();
        orderRepository.lockRequestKey(memberId.toString(), command.requestKey());
        // Catalog를 확인하는 동안 같은 요청이 먼저 주문을 만들었을 수 있다.
        Optional<OrderView> existingOrder = findExistingOrder(command);
        if (existingOrder.isPresent()) {
            return existingOrder.get();
        }
        if (command.cartOrder()) {
            validateCart(memberId, command.items());
        }
        Instant now = orderRepository.databaseTime();
        Order order =
                orderRepository.save(
                        Order.create(memberId, command.requestKey(), command.cartOrder(), now));
        return saveItems(order, command.items(), productsBySkuId, now);
    }

    private Optional<OrderView> findExistingOrder(CreateOrderCommand command) {
        return orderRepository
                .findByMemberIdAndRequestKey(command.memberId(), command.requestKey())
                .map(order -> OrderView.from(order, findItems(order)));
    }

    /**
     * 주문서의 품목 전체를 바꾼다. 결제 대기 주문은 예약을 풀고 새 주문번호를 발급하므로, 호출자는 반환된 주문번호를 사용해야 한다.
     *
     * @throws ProductNotOrderableException 숨김·삭제 등으로 지금 주문할 수 없는 상품이 있을 때
     * @throws CatalogRequestFailedException 상품 정보를 확인하지 못했을 때. 주문은 바꾸지 않는다.
     */
    @Transactional(propagation = Propagation.NEVER)
    public OrderView changeItems(
            UUID memberId, String orderNumber, List<CreateOrderCommand.Item> requestedItems) {
        validateItems(requestedItems);
        Map<Long, ProductDisplay> productsBySkuId = findOrderableProducts(requestedItems);
        return transactionTemplate.execute(
                status -> replaceItems(memberId, orderNumber, requestedItems, productsBySkuId));
    }

    private OrderView replaceItems(
            UUID memberId,
            String orderNumber,
            List<CreateOrderCommand.Item> requestedItems,
            Map<Long, ProductDisplay> productsBySkuId) {
        Order order = findOrderForUpdate(memberId, orderNumber);
        Instant now = orderRepository.databaseTime();
        List<OrderItem> previousItems = findItems(order);
        if (order.getStatus() != Order.Status.DRAFT) {
            order.returnToDraft(now);
            orderReservationService.release(memberId, previousItems);
            log.info("주문 수정으로 주문번호 변경. 이전={}, 현재={}", orderNumber, order.getOrderNumber());
        }
        orderItemRepository.deleteAll(previousItems);
        return saveItems(order, requestedItems, productsBySkuId, now);
    }

    /** 바뀐 판매가와 할인액을 주문서에 반영하고 결제 금액을 반환한다. 결제를 시작한 주문은 바꾸지 않는다. */
    @Transactional
    public long refreshAmount(UUID memberId, String orderNumber) {
        Order order = findOrderForUpdate(memberId, orderNumber);
        if (order.getStatus() == Order.Status.DRAFT) {
            List<OrderItem> orderItems = findItems(order);
            Instant now = orderRepository.databaseTime();
            orderReservationService.applyCurrentPrices(memberId, orderItems, now);
            order.updateAmounts(orderItems, sellerCount(orderItems), now);
        }
        return order.paymentAmount();
    }

    private int sellerCount(List<OrderItem> orderItems) {
        return (int)
                skuService
                        .getSellerIds(orderItems.stream().map(OrderItem::getSkuId).toList())
                        .values()
                        .stream()
                        .distinct()
                        .count();
    }

    private OrderView saveItems(
            Order order,
            List<CreateOrderCommand.Item> requestedItems,
            Map<Long, ProductDisplay> productsBySkuId,
            Instant now) {
        List<OrderItem> orderItems =
                requestedItems.stream()
                        .sorted(Comparator.comparingLong(CreateOrderCommand.Item::skuId))
                        .map(item -> saveItem(order, item, productsBySkuId.get(item.skuId()), now))
                        .toList();
        orderReservationService.applyCurrentPrices(order.getMemberId(), orderItems, now);
        order.updateAmounts(orderItems, sellerCount(orderItems), now);
        return OrderView.from(order, orderItems);
    }

    private OrderItem saveItem(
            Order order, CreateOrderCommand.Item item, ProductDisplay product, Instant now) {
        return orderItemRepository.save(
                OrderItem.create(
                        order.getId(),
                        item.skuId(),
                        item.productVersion(),
                        product.name(),
                        product.optionName(),
                        item.quantity(),
                        item.memberCouponId(),
                        now));
    }

    private List<OrderItem> findItems(Order order) {
        return orderItemRepository.findByOrderIdOrderBySkuId(order.getId());
    }

    private Order findOrderForUpdate(UUID memberId, String orderNumber) {
        return orderRepository
                .findLockedByMemberIdAndOrderNumber(memberId, orderNumber)
                .orElseThrow(() -> new OrderNotFoundException(orderNumber));
    }

    private void validateItems(List<CreateOrderCommand.Item> requestedItems) {
        if (requestedItems == null || requestedItems.isEmpty()) {
            throw new InvalidOrderException("구매할 품목이 필요합니다.");
        }
        if (requestedItems.size() > MAX_ORDER_ITEMS) {
            throw new InvalidOrderException("한 번에 최대 100종류까지 주문할 수 있습니다.");
        }
        Set<Long> selectedSkuIds = new HashSet<>();
        for (CreateOrderCommand.Item item : requestedItems) {
            if (item == null
                    || item.skuId() <= 0
                    || item.productVersion() <= 0
                    || item.quantity() <= 0
                    || !selectedSkuIds.add(item.skuId())) {
                throw new InvalidOrderException("구매 품목의 SKU·버전·수량을 확인해 주세요.");
            }
        }
    }

    /** 요청한 버전이 있고 지금 주문할 수 있는 상품인지 확인하고, 주문 당시 정보를 SKU ID별로 반환한다. */
    private Map<Long, ProductDisplay> findOrderableProducts(
            List<CreateOrderCommand.Item> requestedItems) {
        List<Long> skuIds = requestedItems.stream().map(CreateOrderCommand.Item::skuId).toList();
        Map<Long, Long> productIdsBySkuId = skuService.getProductIds(skuIds);
        List<ProductVersion> productVersions =
                requestedItems.stream()
                        .map(
                                item ->
                                        new ProductVersion(
                                                item.skuId(),
                                                productIdsBySkuId.get(item.skuId()),
                                                item.productVersion()))
                        .toList();
        Map<ProductVersion, ProductDisplay> products = catalogClient.findProducts(productVersions);
        Map<Long, ProductDisplay> productsBySkuId = new HashMap<>();
        for (ProductVersion productVersion : productVersions) {
            ProductDisplay product = products.get(productVersion);
            if (product == null) {
                throw new ProductVersionNotFoundException(
                        productVersion.productId(), productVersion.version());
            }
            if (!product.orderable()) {
                throw new ProductNotOrderableException(productVersion.productId());
            }
            productsBySkuId.put(productVersion.skuId(), product);
        }
        return productsBySkuId;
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
}
