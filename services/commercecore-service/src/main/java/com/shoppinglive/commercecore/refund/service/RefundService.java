package com.shoppinglive.commercecore.refund.service;

import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.refund.dto.*;
import com.shoppinglive.commercecore.refund.entity.*;
import com.shoppinglive.commercecore.refund.exception.RefundConflictException;
import com.shoppinglive.commercecore.refund.repository.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Lazy
@RequiredArgsConstructor
public class RefundService {
    private final RefundRequestRepository requests;
    private final RefundItemRepository items;
    private final RefundOrderItems orders;
    private final RefundPaymentAccess payments;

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
                orders.lock(
                        command.memberId(), command.orderRef(), List.copyOf(quantities.keySet()));
        if (selected.size() != quantities.size()) {
            throw new RefundConflictException("같은 회원의 같은 원주문 품목만 신청할 수 있습니다.");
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
            if (item.getStatus() != OrderItem.Status.PAID
                    && item.getStatus() != OrderItem.Status.PARTIALLY_REFUNDED) {
                throw new RefundConflictException("결제한 품목만 환불할 수 있습니다.");
            }
            var occupied = items.heldOrSucceeded(item.getId());
            int quantity = quantities.get(item.getId());
            int remaining = Math.toIntExact(item.getQuantity() - occupied.getQuantity());
            if (quantity > remaining) {
                throw new RefundConflictException("잔여 환불 수량을 초과했습니다.");
            }
            long allocated =
                    RefundAmountAllocation.allocate(
                            (item.grossAmount() - item.getDiscountAmount()) - occupied.getAmount(),
                            remaining,
                            quantity);
            items.save(
                    new RefundItem(
                            new RefundItemId(request.getId(), item.getId()), quantity, allocated));
            amount = Math.addExact(amount, allocated);
        }
        payments.enqueue(command.orderRef(), request.getId(), amount);
        return new RefundReceipt(request.getId(), request.getStatus(), amount);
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
