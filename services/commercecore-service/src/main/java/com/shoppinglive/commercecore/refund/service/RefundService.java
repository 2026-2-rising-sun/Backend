package com.shoppinglive.commercecore.refund.service;

import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.dto.OrderRefund;
import com.shoppinglive.commercecore.order.dto.SellerAmount;
import com.shoppinglive.commercecore.order.service.OrderRefundService;
import com.shoppinglive.commercecore.refund.dto.RefundCommand;
import com.shoppinglive.commercecore.refund.dto.RefundPaymentResult;
import com.shoppinglive.commercecore.refund.dto.RefundReceipt;
import com.shoppinglive.commercecore.refund.entity.RefundItem;
import com.shoppinglive.commercecore.refund.entity.RefundItemId;
import com.shoppinglive.commercecore.refund.entity.RefundRequest;
import com.shoppinglive.commercecore.refund.entity.RefundStatus;
import com.shoppinglive.commercecore.refund.event.RefundRequestOutbox;
import com.shoppinglive.commercecore.refund.exception.InvalidRefundException;
import com.shoppinglive.commercecore.refund.exception.RefundConflictException;
import com.shoppinglive.commercecore.refund.repository.RefundItemRepository;
import com.shoppinglive.commercecore.refund.repository.RefundRequestRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class RefundService {
    private static final Duration REFUND_PERIOD = Duration.ofHours(168);

    private final RefundRequestRepository refundRequestRepository;
    private final RefundItemRepository refundItemRepository;
    private final OrderRefundService orderRefundService;
    private final SkuService skuService;
    private final CouponRedemptionService couponRedemptionService;
    private final RefundRequestOutbox refundRequestOutbox;

    /** 같은 멱등 키로 다시 부르면 기존 접수를 반환한다. 실패한 환불을 다시 신청하려면 새 멱등 키가 필요하다. */
    @Transactional
    public RefundReceipt requestRefund(RefundCommand command) {
        SortedMap<Long, Integer> quantitiesByItemId = validatedQuantities(command);
        UUID memberId = command.memberId();
        String orderNumber = command.orderRef();
        String fingerprint = fingerprint(orderNumber, quantitiesByItemId);
        int inserted =
                refundRequestRepository.insertIfAbsent(
                        memberId.toString(), command.idempotencyKey(), fingerprint);
        RefundRequest request =
                refundRequestRepository.findByMemberIdAndIdempotencyKey(
                        memberId, command.idempotencyKey());
        if (inserted == 0) {
            if (!fingerprint.equals(request.getRequestFingerprint())) {
                throw new RefundConflictException("같은 키의 환불 대상 또는 수량이 다릅니다.");
            }
            List<RefundItem> existing = findItems(request.getId());
            return new RefundReceipt(
                    request.getId(), request.getStatus(), total(existing), shippingTotal(existing));
        }

        OrderRefundService.LockedOrder order = orderRefundService.lockOrder(memberId, orderNumber);
        Instant paidAt = order.paidAt();
        if (paidAt == null) {
            throw new RefundConflictException("결제한 주문만 환불할 수 있습니다.");
        }
        List<OrderRefundService.Item> orderItems =
                orderRefundService.lockItems(
                        memberId, orderNumber, List.copyOf(quantitiesByItemId.keySet()));
        if (orderItems.size() != quantitiesByItemId.size()) {
            throw new RefundConflictException("같은 회원의 같은 원주문 품목만 신청할 수 있습니다.");
        }
        Instant now = refundRequestRepository.databaseTime();
        if (!isWithinRefundPeriod(paidAt, now)) {
            throw new RefundConflictException("환불 접수 가능 기간이 아닙니다.");
        }

        List<RefundItem> refundItems = new ArrayList<>();
        for (OrderRefundService.Item orderItem : orderItems) {
            refundItems.add(
                    refundItemRepository.save(
                            allocate(
                                    request.getId(),
                                    orderItem,
                                    quantitiesByItemId.get(orderItem.id()))));
        }
        chargeShipping(order, orderItems, refundItems);
        long amount = total(refundItems);
        refundRequestOutbox.record(
                request.getId(), orderNumber, amount, sellerAmounts(orderItems, refundItems), now);
        return new RefundReceipt(
                request.getId(), request.getStatus(), amount, shippingTotal(refundItems));
    }

    static boolean isWithinRefundPeriod(Instant paidAt, Instant now) {
        return now.isBefore(paidAt.plus(REFUND_PERIOD));
    }

    /**
     * Payment의 확정 결과를 한 번만 반영한다. 같은 결과를 다시 받으면 아무것도 바꾸지 않는다.
     *
     * @throws RefundConflictException 저장된 요청과 맞지 않거나 이미 반대 결과로 확정됐을 때
     */
    @Transactional
    public void applyPaymentResult(RefundPaymentResult result) {
        RefundRequest request =
                refundRequestRepository
                        .findLockedById(result.requestId())
                        .orElseThrow(() -> new RefundConflictException("환불 요청을 찾을 수 없습니다."));
        List<RefundItem> refundItems = findItems(request.getId());
        List<Long> orderItemIds =
                refundItems.stream().map(item -> item.getId().getOrderItemId()).toList();
        List<OrderRefundService.Item> orderItems =
                orderRefundService.lockItems(
                        request.getMemberId(), result.orderRef(), orderItemIds);
        if (orderItems.isEmpty() || orderItems.size() != refundItems.size()) {
            throw new RefundConflictException("환불 결과의 원주문이 다릅니다.");
        }
        boolean succeeded = result.status() == RefundStatus.SUCCEEDED;
        if (result.refundedAmount() != (succeeded ? total(refundItems) : 0)) {
            throw new RefundConflictException("환불 결과의 금액이 다릅니다.");
        }
        if (request.applyResult(result.status(), refundRequestRepository.databaseTime())
                && succeeded) {
            restoreResources(request, result.orderRef(), orderItems, refundItems);
        }
    }

    private void restoreResources(
            RefundRequest request,
            String orderNumber,
            List<OrderRefundService.Item> orderItems,
            List<RefundItem> refundItems) {
        // 성공 누계 조회에 이번 결과를 포함한다. 이후 실패하면 상태와 자원 변경이 함께 롤백된다.
        refundRequestRepository.flush();
        Map<Long, RefundItem> refundItemsByOrderItemId = new HashMap<>();
        for (RefundItem refundItem : refundItems) {
            refundItemsByOrderItemId.put(refundItem.getId().getOrderItemId(), refundItem);
        }
        // SKU를 잠그기 전에 SKU 엔티티를 읽지 않는다. 먼저 읽으면 잠근 뒤에도 이전 재고로 계산해 다른 주문의 예약을 덮어쓴다.
        SortedMap<Long, Integer> restockQuantitiesBySkuId = new TreeMap<>();
        Map<Long, Integer> succeededQuantitiesByItemId = new TreeMap<>();
        List<String> memberCouponIds = new ArrayList<>();
        List<OrderRefund.Item> refundedItems = new ArrayList<>();
        for (OrderRefundService.Item orderItem : orderItems) {
            RefundItem refundItem = refundItemsByOrderItemId.get(orderItem.id());
            int succeededQuantity =
                    Math.toIntExact(refundItemRepository.succeededQuantity(orderItem.id()));
            succeededQuantitiesByItemId.put(orderItem.id(), succeededQuantity);
            restockQuantitiesBySkuId.merge(
                    orderItem.skuId(), refundItem.getQuantity(), Math::addExact);
            boolean couponRestored =
                    succeededQuantity == orderItem.quantity() && orderItem.memberCouponId() != null;
            if (couponRestored) {
                memberCouponIds.add(orderItem.memberCouponId());
            }
            refundedItems.add(
                    new OrderRefund.Item(
                            orderItem.id(),
                            refundItem.getQuantity(),
                            refundItem.getRefundAmount(),
                            couponRestored));
        }
        restockQuantitiesBySkuId.forEach(skuService::restock);
        if (!memberCouponIds.isEmpty()) {
            couponRedemptionService.restore(request.getMemberId(), memberCouponIds);
        }
        orderRefundService.recordRefundEvent(
                request.getMemberId(),
                orderNumber,
                new OrderRefund(
                        request.getId(),
                        total(refundItems),
                        shippingTotal(refundItems),
                        request.getUpdatedAt(),
                        refundedItems));
        succeededQuantitiesByItemId.forEach(orderRefundService::recordRefund);
    }

    private static SortedMap<Long, Integer> validatedQuantities(RefundCommand command) {
        if (command == null
                || !hasText(command.orderRef(), 64)
                || !hasText(command.idempotencyKey(), 128)
                || command.items() == null
                || command.items().isEmpty()) {
            throw new InvalidRefundException("환불 요청의 회원·주문·키·품목을 확인하세요.");
        }
        SortedMap<Long, Integer> quantitiesByItemId = new TreeMap<>();
        for (RefundCommand.Item item : command.items()) {
            if (item == null
                    || item.orderItemId() <= 0
                    || item.quantity() <= 0
                    || quantitiesByItemId.putIfAbsent(item.orderItemId(), item.quantity())
                            != null) {
                throw new InvalidRefundException("환불 대상과 수량은 양수이고 품목은 중복될 수 없습니다.");
            }
        }
        return quantitiesByItemId;
    }

    /**
     * 이번 요청에 포함된 판매자의 상품이 이 요청으로 전부 환불 진행 중이거나 완료되고 배송비가 아직 환불되지 않았으면, 그 판매자 품목 한 줄에 배송비를 넣는다. 주문
     * 행을 잠근 상태에서만 호출한다.
     */
    private void chargeShipping(
            OrderRefundService.LockedOrder order,
            List<OrderRefundService.Item> requestedItems,
            List<RefundItem> refundItems) {
        if (order.shippingFee() == 0) {
            return;
        }
        // 성공 누계 조회에 이번 요청의 품목을 포함한다.
        refundItemRepository.flush();
        List<OrderRefundService.Item> allItems = orderRefundService.findItems(order.id());
        Map<Long, UUID> sellerIdsBySkuId =
                skuService.getSellerIds(
                        allItems.stream().map(OrderRefundService.Item::skuId).toList());
        long shippingFeePerSeller =
                order.shippingFee() / new HashSet<>(sellerIdsBySkuId.values()).size();
        Map<Long, RefundItem> refundItemsByOrderItemId = new HashMap<>();
        for (RefundItem refundItem : refundItems) {
            refundItemsByOrderItemId.put(refundItem.getId().getOrderItemId(), refundItem);
        }
        Set<UUID> requestedSellerIds = new TreeSet<>();
        for (OrderRefundService.Item item : requestedItems) {
            requestedSellerIds.add(sellerIdsBySkuId.get(item.skuId()));
        }
        for (UUID sellerId : requestedSellerIds) {
            List<OrderRefundService.Item> sellerItems =
                    allItems.stream()
                            .filter(item -> sellerId.equals(sellerIdsBySkuId.get(item.skuId())))
                            .toList();
            boolean allHeld =
                    sellerItems.stream()
                            .allMatch(
                                    item ->
                                            refundItemRepository
                                                            .heldOrSucceeded(item.id())
                                                            .getQuantity()
                                                    == item.quantity());
            if (allHeld
                    && refundItemRepository.shippingRefunded(order.id(), sellerId.toString())
                            == 0) {
                sellerItems.stream()
                        .map(item -> refundItemsByOrderItemId.get(item.id()))
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElseThrow()
                        .chargeShipping(shippingFeePerSeller);
            }
        }
    }

    private RefundItem allocate(long requestId, OrderRefundService.Item orderItem, int quantity) {
        if (!orderItem.refundable()) {
            throw new RefundConflictException("결제한 품목만 환불할 수 있습니다.");
        }
        RefundItemRepository.Totals occupied = refundItemRepository.heldOrSucceeded(orderItem.id());
        int remainingQuantity = Math.toIntExact(orderItem.quantity() - occupied.getQuantity());
        if (quantity > remainingQuantity) {
            throw new RefundConflictException("잔여 환불 수량을 초과했습니다.");
        }
        long paidAmount =
                Math.multiplyExact(orderItem.unitPrice(), orderItem.quantity())
                        - orderItem.discountAmount();
        long refundAmount =
                RefundAmountAllocation.allocate(
                        paidAmount - occupied.getAmount(), remainingQuantity, quantity);
        return new RefundItem(
                new RefundItemId(requestId, orderItem.id()), quantity, refundAmount, 0);
    }

    /** 0원인 품목만 환불해도 Payment의 결과를 받을 수 있도록 0원 판매자도 포함한다. */
    private List<SellerAmount> sellerAmounts(
            List<OrderRefundService.Item> orderItems, List<RefundItem> refundItems) {
        Map<Long, Long> amountsByItemId = new HashMap<>();
        for (RefundItem refundItem : refundItems) {
            amountsByItemId.put(
                    refundItem.getId().getOrderItemId(),
                    refundItem.getRefundAmount() + refundItem.getShippingAmount());
        }
        Map<Long, UUID> sellerIdsBySkuId =
                skuService.getSellerIds(
                        orderItems.stream().map(OrderRefundService.Item::skuId).toList());
        Map<UUID, Long> amountsBySellerId = new TreeMap<>();
        for (OrderRefundService.Item orderItem : orderItems) {
            amountsBySellerId.merge(
                    sellerIdsBySkuId.get(orderItem.skuId()),
                    amountsByItemId.get(orderItem.id()),
                    Math::addExact);
        }
        return amountsBySellerId.entrySet().stream()
                .map(entry -> new SellerAmount(entry.getKey(), entry.getValue()))
                .toList();
    }

    private List<RefundItem> findItems(long requestId) {
        return refundItemRepository.findByIdRefundRequestIdOrderByIdOrderItemIdAsc(requestId);
    }

    private static long total(List<RefundItem> refundItems) {
        return refundItems.stream()
                .mapToLong(item -> Math.addExact(item.getRefundAmount(), item.getShippingAmount()))
                .reduce(0L, Math::addExact);
    }

    private static long shippingTotal(List<RefundItem> refundItems) {
        return refundItems.stream().mapToLong(RefundItem::getShippingAmount).sum();
    }

    private static boolean hasText(String value, int maxLength) {
        return value != null && !value.isBlank() && value.length() <= maxLength;
    }

    private static String fingerprint(
            String orderNumber, SortedMap<Long, Integer> quantitiesByItemId) {
        StringBuilder canonical =
                new StringBuilder().append(orderNumber.length()).append(':').append(orderNumber);
        quantitiesByItemId.forEach(
                (itemId, quantity) ->
                        canonical.append('|').append(itemId).append(':').append(quantity));
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
