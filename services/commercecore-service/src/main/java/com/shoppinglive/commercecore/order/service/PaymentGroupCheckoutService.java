package com.shoppinglive.commercecore.order.service;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.cart.entity.CartItem;
import com.shoppinglive.commercecore.cart.repository.CartItemRepository;
import com.shoppinglive.commercecore.coupon.service.CouponPreviewService;
import com.shoppinglive.commercecore.coupon.service.CouponReservationService;
import com.shoppinglive.commercecore.order.dto.OrderResponse;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderAmounts;
import com.shoppinglive.commercecore.order.entity.OrderStatus;
import com.shoppinglive.commercecore.order.entity.PaymentGroup;
import com.shoppinglive.commercecore.order.event.PaymentGroupEventPublisher;
import com.shoppinglive.commercecore.order.repository.OrderJpaRepository;
import com.shoppinglive.commercecore.order.repository.PaymentGroupRepository;
import com.shoppinglive.commercecore.order.service.PaymentGroupService.Creation;
import com.shoppinglive.commercecore.order.service.PaymentGroupService.GroupResponse;
import com.shoppinglive.commercecore.order.service.PaymentGroupService.Item;
import com.shoppinglive.commercecore.order.service.PaymentGroupService.Quote;
import com.shoppinglive.commercecore.order.service.PaymentGroupService.Selection;
import com.shoppinglive.commercecore.product.dto.ProductSnapshot;
import com.shoppinglive.commercecore.product.service.ProductLookup;
import com.shoppinglive.commercecore.sku.dto.SkuView;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class PaymentGroupCheckoutService {
    private static final List<OrderStatus> ACTIVE =
            List.of(OrderStatus.PENDING_PAYMENT, OrderStatus.PAYMENT_CONFIRMING);
    private final PaymentGroupRepository groups;
    private final OrderJpaRepository orders;
    private final CartItemRepository cart;
    private final LegacyOrderSkuService legacyOrderSkus;
    private final com.shoppinglive.commercecore.sku.service.SkuService skus;
    private final ProductLookup productLookup;
    private final PurchaseGuard guard;
    private final TransactionTemplate tx;
    private final ObjectMapper mapper;
    private final OrderNumberGenerator numbers;
    private final CouponPreviewService couponPreview;
    private final CouponReservationService couponReservations;
    private final PaymentGroupEventPublisher notificationEvents;
    private final OrderTimeSource time;
    private final java.time.Duration expiration;
    @PersistenceContext private EntityManager entityManager;

    PaymentGroupCheckoutService(
            PaymentGroupRepository groups,
            OrderJpaRepository orders,
            CartItemRepository cart,
            LegacyOrderSkuService legacyOrderSkus,
            com.shoppinglive.commercecore.sku.service.SkuService skus,
            ProductLookup productLookup,
            PurchaseGuard guard,
            TransactionTemplate tx,
            ObjectMapper mapper,
            OrderNumberGenerator numbers,
            CouponPreviewService couponPreview,
            CouponReservationService couponReservations,
            PaymentGroupEventPublisher notificationEvents,
            OrderTimeSource time,
            @org.springframework.beans.factory.annotation.Value(
                            "${commercecore.order.expiration.duration:PT10M}")
                    java.time.Duration expiration) {
        this.groups = groups;
        this.orders = orders;
        this.cart = cart;
        this.legacyOrderSkus = legacyOrderSkus;
        this.skus = skus;
        this.productLookup = productLookup;
        this.guard = guard;
        this.tx = tx;
        this.mapper = mapper;
        this.numbers = numbers;
        this.couponPreview = couponPreview;
        this.couponReservations = couponReservations;
        this.notificationEvents = notificationEvents;
        this.time = time;
        this.expiration = expiration;
    }

    Quote preview(String memberId, List<Selection> selections, String couponId) {
        List<Selection> validatedSelections = validateSelections(selections);
        List<Item> items = new ArrayList<>();
        long totalAmount = 0;
        for (Selection selection : validatedSelections) {
            CartItem cartItem = loadCartItemAtSelectedVersion(memberId, selection);
            String productName =
                    productLookup
                            .findProduct(cartItem.getProductId())
                            .orElseThrow(() -> error(ErrorCode.NOT_FOUND, "상품을 찾을 수 없습니다."))
                            .name();
            var sku =
                    legacyOrderSkus.requireSingleSku(cartItem.getProductId(), cartItem.getSkuId());
            if (!sku.status().canAcceptNewOrder() || sku.available() < cartItem.getQuantity()) {
                throw conflict("구매할 수 없는 상품 또는 재고 부족입니다.");
            }
            long amount = OrderAmounts.total(sku.price(), cartItem.getQuantity());
            totalAmount = addAmount(totalAmount, amount);
            items.add(
                    new Item(
                            cartItem.getId(),
                            cartItem.getVersion(),
                            cartItem.getProductId(),
                            productName,
                            cartItem.getQuantity(),
                            sku.price(),
                            amount,
                            0L,
                            amount));
        }
        CouponPreviewService.Preview discount =
                couponPreview.preview(
                        memberId,
                        couponId,
                        items.stream()
                                .map(
                                        item ->
                                                new CouponPreviewService.PricedItem(
                                                        "cart:" + item.itemId(),
                                                        item.productId(),
                                                        item.totalAmount()))
                                .toList());
        List<Item> discountedItems =
                items.stream()
                        .map(
                                item ->
                                        item.withDiscount(
                                                discount.itemDiscounts()
                                                        .get("cart:" + item.itemId())))
                        .toList();
        return new Quote(
                discountedItems,
                totalAmount,
                discount.couponId(),
                discount.discountAmount(),
                discount.payableAmount());
    }

    private CartItem loadCartItemAtSelectedVersion(String memberId, Selection selection) {
        CartItem cartItem =
                cart.findByIdAndMemberId(selection.itemId(), memberId)
                        .orElseThrow(() -> error(ErrorCode.NOT_FOUND, "장바구니 항목을 찾을 수 없습니다."));
        if (!Objects.equals(cartItem.getVersion(), selection.version())) {
            throw conflict("장바구니가 변경되었습니다. 다시 확인해 주세요.");
        }
        return cartItem;
    }

    CouponPreviewService.Preview previewSingle(
            String member, String couponId, long productId, long totalAmount) {
        return couponPreview.preview(
                member,
                couponId,
                List.of(new CouponPreviewService.PricedItem("single", productId, totalAmount)));
    }

    Creation create(
            String member,
            List<Selection> selections,
            String buyer,
            String phone,
            long expectedTotalAmount,
            String couponId,
            String rawKey) {
        String key = "cart:" + fingerprint(rawKey).substring(0, 59);
        List<Selection> selected = validateSelections(selections);
        String fingerprint;
        if (couponId == null) {
            fingerprint = fingerprint(List.of(selected, buyer, phone, expectedTotalAmount));
        } else {
            fingerprint =
                    fingerprint(List.of(selected, buyer, phone, expectedTotalAmount, couponId));
        }
        Optional<PaymentGroup> existing = groups.findByMemberIdAndRequestKey(member, key);
        if (existing.isPresent()) {
            return replay(existing.get(), fingerprint);
        }
        Quote quote = preview(member, selected, couponId);
        guard.ensureMemberLockRow(member);
        return tx.execute(
                t -> {
                    guard.lock(member);
                    Optional<PaymentGroup> existingAfterLock =
                            groups.findByMemberIdAndRequestKey(member, key);
                    if (existingAfterLock.isPresent()) {
                        return replay(existingAfterLock.get(), fingerprint);
                    }
                    guard.requireNoActivePurchase(member);
                    lockQuotedCartItems(member, quote.items());
                    var selectedSkuIdByProductId = new HashMap<Long, Long>();
                    for (Item item : quote.items()) {
                        CartItem cartItem = cart.findById(item.itemId()).orElseThrow();
                        selectedSkuIdByProductId.put(item.productId(), cartItem.getSkuId());
                    }
                    var lockedSkus = legacyOrderSkus.lockForNewOrder(selectedSkuIdByProductId);
                    var lockedSkuByProductId =
                            lockedSkus.stream().collect(toMap(SkuView::productId, identity()));
                    var productsById =
                            productLookup.findProducts(selectedSkuIdByProductId.keySet()).stream()
                                    .collect(toMap(ProductSnapshot::id, identity()));
                    long totalAmount =
                            validateLockedSkusAndCalculateTotal(
                                    quote.items(), lockedSkuByProductId);
                    if (totalAmount != expectedTotalAmount) {
                        throw conflict("주문 금액이 변경되었습니다. 다시 확인해 주세요.");
                    }
                    couponReservations.reserve(member, couponId);
                    PaymentGroup group =
                            groups.saveAndFlush(
                                    new PaymentGroup(
                                            "PG-" + UUID.randomUUID(),
                                            member,
                                            key,
                                            fingerprint,
                                            totalAmount,
                                            time.now().plus(expiration),
                                            quote.discountAmount(),
                                            couponId));
                    for (Item item : quote.items()) {
                        var lockedSku = lockedSkuByProductId.get(item.productId());
                        String sellerId;
                        if (productsById.containsKey(item.productId())) {
                            sellerId = productsById.get(item.productId()).sellerId();
                        } else {
                            sellerId = null;
                        }
                        Order order =
                                Order.createForSku(
                                        numbers.generate(),
                                        lockedSku.skuId(),
                                        item.productId(),
                                        sellerId,
                                        item.quantity(),
                                        item.unitPrice(),
                                        buyer,
                                        phone,
                                        member,
                                        item.productName(),
                                        null,
                                        group.getExpiresAt(),
                                        item.itemId(),
                                        expectedTotalAmount,
                                        item.discountAmount());
                        order.attachGroup(group, item.version());
                        orders.saveAndFlush(order);
                        skus.reserve(lockedSku.skuId(), item.quantity());
                    }
                    notificationEvents.publish("PaymentGroupCreated", group.getId(), Map.of());
                    var savedGroup = groups.findById(group.getId()).orElseThrow();
                    return new Creation(loadGroupResponse(savedGroup), true);
                });
    }

    private long validateLockedSkusAndCalculateTotal(
            List<Item> quotedItems, Map<Long, SkuView> lockedSkuByProductId) {
        long totalAmount = 0;
        for (Item quotedItem : quotedItems) {
            SkuView lockedSku = lockedSkuByProductId.get(quotedItem.productId());
            if (!lockedSku.status().canAcceptNewOrder()) {
                throw conflict("판매 중인 상품이 아닙니다.");
            }
            if (lockedSku.price() != quotedItem.unitPrice()) {
                throw conflict("가격이 변경되었습니다. 주문서를 다시 확인해 주세요.");
            }
            long itemAmount = OrderAmounts.total(lockedSku.price(), quotedItem.quantity());
            totalAmount = addAmount(totalAmount, itemAmount);
        }
        return totalAmount;
    }

    private void lockQuotedCartItems(String member, List<Item> items) {
        // 원본 행을 먼저 잠가 이후 결제 성공 처리가 중간에 수정된 항목을 삭제하지 않도록 한다.
        for (Item item : items) {
            CartItem current =
                    cart.lockOwned(item.itemId(), member)
                            .orElseThrow(() -> error(ErrorCode.NOT_FOUND, "장바구니 항목을 찾을 수 없습니다."));
            entityManager.refresh(current);
            if (!Objects.equals(current.getVersion(), item.version())) {
                throw conflict("장바구니가 변경되었습니다.");
            }
        }
    }

    PaymentGroup bindSingle(
            Order order,
            String requestKey,
            Long sourceVersion,
            String couponId,
            long discountAmount) {
        if (requestKey == null) {
            requestKey = UUID.randomUUID().toString();
        }
        String key = "single:" + requestKey;
        // 주문 멱등 키는 별도로 구성해 결제 묶음 키와 장바구니 요청 키가 충돌하지 않도록 한다.
        if (key.length() > 64) {
            key = "single:" + fingerprint(key).substring(0, 57);
        }
        couponReservations.reserve(order.getMemberId(), couponId);
        String couponFingerprintValue;
        if (couponId == null) {
            couponFingerprintValue = "";
        } else {
            couponFingerprintValue = couponId;
        }
        PaymentGroup group =
                groups.saveAndFlush(
                        new PaymentGroup(
                                "PG-" + UUID.randomUUID(),
                                order.getMemberId(),
                                key,
                                fingerprint(
                                        List.of(
                                                order.getOrderNumber(),
                                                couponFingerprintValue,
                                                discountAmount)),
                                order.getTotalAmount(),
                                order.getExpiresAt(),
                                discountAmount,
                                couponId));
        order.attachGroup(group, sourceVersion);
        orders.saveAndFlush(order);
        notificationEvents.publish("PaymentGroupCreated", group.getId(), Map.of());
        return group;
    }

    GroupResponse get(String member, String number) {
        return tx.execute(t -> loadGroupResponse(owned(member, number)));
    }

    Optional<GroupResponse> active(String member) {
        return tx.execute(
                t ->
                        groups.findByMemberIdAndStatusIn(member, ACTIVE).stream()
                                .filter(g -> g.usesLegacyExecution())
                                .findFirst()
                                .map(this::loadGroupResponse));
    }

    private PaymentGroup owned(String member, String number) {
        return groups.findByGroupNumberAndMemberId(number, member)
                .filter(g -> g.usesLegacyExecution())
                .orElseThrow(() -> error(ErrorCode.NOT_FOUND, "주문 묶음을 찾을 수 없습니다."));
    }

    private GroupResponse loadGroupResponse(PaymentGroup group) {
        var items = orders.findByPaymentGroupIdOrderByIdAsc(group.getId());
        return new GroupResponse(
                group.getGroupNumber(),
                group.getStatus(),
                group.getTotalAmount(),
                group.getDiscountAmount(),
                group.getPayableAmount(),
                group.getCouponId(),
                group.getExpiresAt(),
                group.getProcessingExpiresAt(),
                items.stream().map(OrderResponse::from).toList(),
                group.getPaymentId());
    }

    private Creation replay(PaymentGroup group, String requestFingerprint) {
        if (!group.getFingerprint().equals(requestFingerprint)) {
            throw conflict("다른 주문 요청에 사용된 멱등키입니다.");
        }
        return new Creation(get(group.getMemberId(), group.getGroupNumber()), false);
    }

    private List<Selection> validateSelections(List<Selection> inputs) {
        if (inputs == null || inputs.isEmpty() || inputs.size() > 100) {
            throw error(ErrorCode.INVALID_REQUEST, "상품을 1~100개 선택해 주세요.");
        }
        Set<Long> selectedItemIds = new HashSet<>();
        for (Selection selection : inputs) {
            if (selection == null
                    || selection.itemId() == null
                    || selection.itemId() < 1
                    || selection.version() == null
                    || selection.version() < 0
                    || !selectedItemIds.add(selection.itemId())) {
                throw error(ErrorCode.INVALID_REQUEST, "항목 ID·버전 또는 중복 선택이 올바르지 않습니다.");
            }
        }
        return inputs.stream().sorted(Comparator.comparing(Selection::itemId)).toList();
    }

    private String fingerprint(Object value) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(mapper.writeValueAsBytes(value)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static long addAmount(long subtotal, long itemAmount) {
        try {
            return Math.addExact(subtotal, itemAmount);
        } catch (ArithmeticException e) {
            throw error(ErrorCode.INVALID_REQUEST, "주문 금액이 너무 큽니다.");
        }
    }

    private static BusinessException conflict(String message) {
        return error(ErrorCode.CONFLICT, message);
    }

    private static BusinessException error(ErrorCode code, String message) {
        return new BusinessException(code, message);
    }
}
