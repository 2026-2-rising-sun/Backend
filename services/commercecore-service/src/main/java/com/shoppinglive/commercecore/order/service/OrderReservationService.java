package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.coupon.dto.CouponItemDiscount;
import com.shoppinglive.commercecore.coupon.dto.CouponItemSelection;
import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 주문 품목의 재고와 쿠폰을 함께 다룬다. 동시 주문의 교착을 줄이도록 품목은 SKU ID 순서로 받는다. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class OrderReservationService {
    private final SkuService skuService;
    private final CouponRedemptionService couponRedemptionService;

    /** 예약하지 않고 현재 판매가와 할인액을 품목에 반영한다. */
    public void applyCurrentPrices(UUID memberId, List<OrderItem> orderItems, Instant now) {
        Map<Long, Long> unitPricesBySkuId = new HashMap<>();
        for (OrderItem item : orderItems) {
            unitPricesBySkuId.put(item.getSkuId(), skuService.getOrderPrice(item.getSkuId()));
        }
        List<CouponItemSelection> selections = couponSelections(orderItems, unitPricesBySkuId);
        applyPrices(
                orderItems,
                unitPricesBySkuId,
                selections.isEmpty()
                        ? List.of()
                        : couponRedemptionService.preview(memberId, selections, now),
                now);
    }

    /** 재고와 쿠폰을 예약한다. 주문서에 저장한 단가나 할인액이 바뀌었으면 true를 반환한다. */
    public boolean reserve(UUID memberId, List<OrderItem> orderItems, Instant now) {
        Map<Long, Long> unitPricesBySkuId = new HashMap<>();
        for (OrderItem item : orderItems) {
            unitPricesBySkuId.put(
                    item.getSkuId(),
                    skuService.reserveForOrder(item.getSkuId(), item.getQuantity()));
        }
        List<CouponItemSelection> selections = couponSelections(orderItems, unitPricesBySkuId);
        return applyPrices(
                orderItems,
                unitPricesBySkuId,
                selections.isEmpty()
                        ? List.of()
                        : couponRedemptionService.reserve(memberId, selections, now),
                now);
    }

    public void confirm(UUID memberId, List<OrderItem> orderItems) {
        for (OrderItem item : orderItems) {
            skuService.consume(item.getSkuId(), item.getQuantity());
        }
        couponRedemptionService.confirmUse(memberId, linkedCouponIds(orderItems));
    }

    public void release(UUID memberId, List<OrderItem> orderItems) {
        for (OrderItem item : orderItems) {
            skuService.release(item.getSkuId(), item.getQuantity());
        }
        couponRedemptionService.release(memberId, linkedCouponIds(orderItems));
    }

    private boolean applyPrices(
            List<OrderItem> orderItems,
            Map<Long, Long> unitPricesBySkuId,
            List<CouponItemDiscount> discounts,
            Instant now) {
        Map<Long, Long> discountsByItemId = new HashMap<>();
        for (CouponItemDiscount discount : discounts) {
            discountsByItemId.put(discount.itemId(), discount.discountAmount());
        }
        boolean changed = false;
        for (OrderItem item : orderItems) {
            changed |=
                    item.applyPrice(
                            unitPricesBySkuId.get(item.getSkuId()),
                            discountsByItemId.getOrDefault(item.getId(), 0L),
                            now);
        }
        return changed;
    }

    private List<CouponItemSelection> couponSelections(
            List<OrderItem> orderItems, Map<Long, Long> unitPricesBySkuId) {
        return orderItems.stream()
                .filter(item -> item.getMemberCouponId() != null)
                .map(
                        item ->
                                new CouponItemSelection(
                                        item.getId(),
                                        item.getSkuId(),
                                        unitPricesBySkuId.get(item.getSkuId()),
                                        item.getQuantity(),
                                        item.getMemberCouponId()))
                .toList();
    }

    private List<String> linkedCouponIds(List<OrderItem> orderItems) {
        return orderItems.stream()
                .map(OrderItem::getMemberCouponId)
                .filter(Objects::nonNull)
                .toList();
    }
}
