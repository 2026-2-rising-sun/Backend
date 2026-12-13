package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.service.CartService;
import com.shoppinglive.commercecore.coupon.dto.CouponItemDiscount;
import com.shoppinglive.commercecore.coupon.dto.CouponItemSelection;
import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.client.catalog.CatalogProductVersionClient;
import com.shoppinglive.commercecore.order.dto.*;
import com.shoppinglive.commercecore.order.entity.*;
import com.shoppinglive.commercecore.order.exception.ProductVersionNotFoundException;
import com.shoppinglive.commercecore.order.repository.*;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OrderService {
    private final OrderRepository orders;
    private final OrderItemRepository items;
    private final SkuService skus;
    private final CartService carts;
    private final CouponRedemptionService coupons;
    private final ObjectProvider<CatalogProductVersionClient> catalogClients;
    private final JdbcTemplate jdbc;

    @Transactional
    public OrderView createOrder(CreateOrderCommand command) {
        UUID memberId = command.memberId();
        String key = command.requestKey();
        if (key == null || key.isBlank() || key.length() > 128) {
            throw new IllegalArgumentException("주문 키가 올바르지 않습니다.");
        }
        // 아직 주문 행이 없는 최초 요청도 같은 회원·키 단위로 직렬화한다.
        jdbc.query(
                "select pg_advisory_xact_lock(hashtext(?), hashtext(?))",
                (ResultSetExtractor<Void>) rs -> null,
                memberId.toString(),
                key);
        Optional<Order> existing = orders.findByMemberIdAndRequestKey(memberId, key);
        if (existing.isPresent()) {
            Order order = existing.get();
            return OrderView.from(order, items.findByOrderIdOrderBySkuId(order.getId()));
        }
        List<CreateOrderCommand.Item> lines = validatedItems(command);
        CatalogProductVersionClient catalog = catalogClients.getIfAvailable();
        if (catalog == null) {
            throw new IllegalStateException("Catalog 상품 버전 조회가 구성되지 않았습니다.");
        }
        for (CreateOrderCommand.Item line : lines) {
            long productId = skus.getOrderProductId(line.skuId());
            if (!catalog.exists(productId, line.productVersion())) {
                throw new ProductVersionNotFoundException(productId, line.productVersion());
            }
        }
        if (command.cartOrder()) {
            validateCart(memberId, lines);
        }
        Instant now = orders.databaseTime();
        Order order =
                orders.save(
                        Order.create(
                                memberId, key, command.cartOrder(), now, now.plusSeconds(600)));
        Map<Long, OrderItem> itemsById = new LinkedHashMap<>();
        List<CouponItemSelection> selections = new ArrayList<>();
        for (CreateOrderCommand.Item line : lines) {
            long price = skus.reserveForOrder(line.skuId(), line.quantity());
            OrderItem item =
                    items.save(
                            OrderItem.create(
                                    order.getId(),
                                    line.skuId(),
                                    line.productVersion(),
                                    line.quantity(),
                                    price,
                                    now));
            itemsById.put(item.getId(), item);
            if (line.memberCouponId() != null) {
                selections.add(
                        new CouponItemSelection(
                                item.getId(),
                                line.skuId(),
                                price,
                                line.quantity(),
                                line.memberCouponId()));
            }
        }
        if (!selections.isEmpty()) {
            for (CouponItemDiscount discount : coupons.reserve(memberId, selections)) {
                itemsById
                        .get(discount.itemId())
                        .applyCoupon(discount.memberCouponId(), discount.discountAmount());
            }
        }
        itemsById.values().forEach(order::include);
        if (order.getTotalAmount() - order.getDiscountAmount() != command.expectedAmount()) {
            throw new IllegalArgumentException("주문서에서 확인한 결제 금액이 변경되었습니다.");
        }
        return OrderView.from(order, List.copyOf(itemsById.values()));
    }

    private List<CreateOrderCommand.Item> validatedItems(CreateOrderCommand command) {
        if (command.items() == null || command.items().isEmpty()) {
            throw new IllegalArgumentException("구매할 품목이 필요합니다.");
        }
        if (command.cartOrder() && command.items().size() > 100) {
            throw new IllegalArgumentException("장바구니 주문은 최대 100개 SKU를 선택할 수 있습니다.");
        }
        Set<Long> selectedSkuIds = new HashSet<>();
        for (CreateOrderCommand.Item line : command.items()) {
            if (line == null
                    || line.skuId() <= 0
                    || line.productVersion() <= 0
                    || line.quantity() <= 0
                    || !selectedSkuIds.add(line.skuId())) {
                throw new IllegalArgumentException("구매 품목의 SKU·버전·수량을 확인해 주세요.");
            }
        }
        return command.items().stream()
                .sorted(Comparator.comparingLong(CreateOrderCommand.Item::skuId))
                .toList();
    }

    private void validateCart(UUID memberId, List<CreateOrderCommand.Item> lines) {
        Map<Long, Integer> quantityBySkuId = new HashMap<>();
        carts.listItems(memberId)
                .forEach(item -> quantityBySkuId.put(item.skuId(), item.quantity()));
        for (CreateOrderCommand.Item line : lines) {
            Integer quantity = quantityBySkuId.get(line.skuId());
            if (quantity == null) {
                throw new CartItemNotFoundException();
            }
            if (quantity != line.quantity()) {
                throw new IllegalArgumentException("장바구니 수량이 변경되었습니다.");
            }
        }
    }
}
