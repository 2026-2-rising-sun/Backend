package com.shoppinglive.commercecore.refund.service;

import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.service.OrderRefundService;
import com.shoppinglive.commercecore.refund.dto.*;
import com.shoppinglive.commercecore.refund.entity.*;
import com.shoppinglive.commercecore.refund.exception.RefundConflictException;
import com.shoppinglive.commercecore.refund.repository.*;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class RefundService {
    private final RefundRequestRepository requests;
    private final RefundItemRepository items;
    private final OrderRefundService orders;
    private final SkuService skus;
    private final CouponRedemptionService coupons;
    private final ObjectProvider<RefundPaymentAccess> paymentAccess;

    @Transactional
    public RefundReceipt requestRefund(RefundCommand command) {
        if (command == null
                || !valid(command.memberId(), 36)
                || !valid(command.orderRef(), 64)
                || !valid(command.idempotencyKey(), 128)
                || command.items() == null
                || command.items().isEmpty()) {
            throw new IllegalArgumentException("환불 요청의 회원·주문·키·품목을 확인하세요.");
        }
        var quantities = new TreeMap<Long, Integer>();
        for (var item : command.items()) {
            if (item == null
                    || item.orderItemId() <= 0
                    || item.quantity() <= 0
                    || quantities.putIfAbsent(item.orderItemId(), item.quantity()) != null) {
                throw new IllegalArgumentException("환불 대상과 수량은 양수이고 품목은 중복될 수 없습니다.");
            }
        }
        String fingerprint = fingerprint(command.orderRef(), quantities);
        int inserted =
                requests.insertIfAbsent(command.memberId(), command.idempotencyKey(), fingerprint);
        var request =
                requests.findByMemberIdAndIdempotencyKey(
                        command.memberId(), command.idempotencyKey());
        if (inserted == 0) {
            if (!fingerprint.equals(request.getRequestFingerprint())) {
                throw new RefundConflictException("같은 키의 환불 대상 또는 수량이 다릅니다.");
            }
            return new RefundReceipt(
                    request.getId(), request.getStatus(), total(storedItems(request.getId())));
        }
        var selected =
                orders.lockItems(
                        command.memberId(), command.orderRef(), List.copyOf(quantities.keySet()));
        if (selected.size() != quantities.size()) {
            throw new RefundConflictException("같은 회원의 같은 원주문 품목만 신청할 수 있습니다.");
        }
        var payments = paymentAccess.getIfAvailable();
        if (payments == null) {
            throw new IllegalStateException("고객 환불 Payment 연동이 구성되지 않았습니다.");
        }
        Instant approvedAt =
                payments.requireRefundableApproval(command.memberId(), command.orderRef());
        Instant now = Instant.now();
        if (approvedAt == null
                || approvedAt.isAfter(now)
                || !now.isBefore(approvedAt.plus(Duration.ofHours(168)))) {
            throw new RefundConflictException("환불 접수 가능 기간이 아닙니다.");
        }
        long amount = 0;
        for (var item : selected) {
            if (!item.refundable()) {
                throw new RefundConflictException("결제한 품목만 환불할 수 있습니다.");
            }
            var occupied = items.heldOrSucceeded(item.id());
            int quantity = quantities.get(item.id());
            int remaining = Math.toIntExact(item.quantity() - occupied.getQuantity());
            if (quantity > remaining) {
                throw new RefundConflictException("잔여 환불 수량을 초과했습니다.");
            }
            long paidAmount =
                    Math.multiplyExact(item.unitPrice(), item.quantity()) - item.discountAmount();
            long allocated =
                    RefundAmountAllocation.allocate(
                            paidAmount - occupied.getAmount(), remaining, quantity);
            items.save(
                    new RefundItem(
                            new RefundItemId(request.getId(), item.id()), quantity, allocated));
            amount = Math.addExact(amount, allocated);
        }
        payments.enqueue(command.orderRef(), request.getId(), amount);
        return new RefundReceipt(request.getId(), request.getStatus(), amount);
    }

    @Transactional
    public void applyPaymentResult(RefundPaymentResult result) {
        if (result == null || !valid(result.orderRef(), 64) || result.requestId() <= 0) {
            throw new IllegalArgumentException("환불 결과의 주문번호와 요청 ID를 확인하세요.");
        }
        var request =
                requests.findLockedById(result.requestId())
                        .orElseThrow(() -> new RefundConflictException("환불 요청을 찾을 수 없습니다."));
        var lines = storedItems(request.getId());
        if (lines.isEmpty() || total(lines) != result.requestedAmount()) {
            throw new RefundConflictException("환불 결과의 요청 금액이 다릅니다.");
        }
        var ids = lines.stream().map(line -> line.getId().getOrderItemId()).toList();
        var selected = orders.lockItems(request.getMemberId(), result.orderRef(), ids);
        if (selected.size() != lines.size()) {
            throw new RefundConflictException("환불 결과의 원주문이 다릅니다.");
        }
        if (!request.applyResult(result.status(), Instant.now())
                || result.status() != RefundStatus.SUCCEEDED) {
            return;
        }

        // 성공 누계 조회에 이번 결과를 포함한다. 이후 실패하면 상태와 자원 변경이 함께 롤백된다.
        requests.flush();
        var refundedQuantityByItemId = new HashMap<Long, Integer>();
        lines.forEach(
                line ->
                        refundedQuantityByItemId.put(
                                line.getId().getOrderItemId(), line.getQuantity()));
        var restockQuantityBySkuId = new TreeMap<Long, Integer>();
        var successfulQuantityByItemId = new TreeMap<Long, Integer>();
        var couponIds = new ArrayList<String>();
        for (var item : selected) {
            int succeeded = Math.toIntExact(items.succeededQuantity(item.id()));
            successfulQuantityByItemId.put(item.id(), succeeded);
            restockQuantityBySkuId.merge(
                    item.skuId(), refundedQuantityByItemId.get(item.id()), Math::addExact);
            if (succeeded == item.quantity() && item.memberCouponId() != null) {
                couponIds.add(item.memberCouponId());
            }
        }
        restockQuantityBySkuId.forEach(skus::restock);
        if (!couponIds.isEmpty()) {
            coupons.restore(request.getMemberId(), couponIds);
        }
        successfulQuantityByItemId.forEach(orders::recordRefund);
    }

    private List<RefundItem> storedItems(long id) {
        return items.findByIdRefundRequestIdOrderByIdOrderItemIdAsc(id);
    }

    private static long total(List<RefundItem> items) {
        return items.stream().mapToLong(RefundItem::getRefundAmount).reduce(0L, Math::addExact);
    }

    private static boolean valid(String value, int max) {
        return value != null && !value.isBlank() && value.length() <= max;
    }

    private static String fingerprint(String orderRef, SortedMap<Long, Integer> quantities) {
        StringBuilder canonical =
                new StringBuilder().append(orderRef.length()).append(':').append(orderRef);
        quantities.forEach(
                (id, quantity) -> canonical.append('|').append(id).append(':').append(quantity));
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
