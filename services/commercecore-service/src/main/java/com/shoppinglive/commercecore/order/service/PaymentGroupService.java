package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.coupon.service.CouponPreviewService;
import com.shoppinglive.commercecore.order.dto.OrderResponse;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderStatus;
import com.shoppinglive.commercecore.order.entity.PaymentGroup;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
public class PaymentGroupService {
    public record Selection(Long itemId, Long version) {}

    public record Item(
            Long itemId,
            Long version,
            Long productId,
            String productName,
            Integer quantity,
            Long unitPrice,
            Long totalAmount,
            Long discountAmount,
            Long payableAmount) {
        Item withDiscount(long itemDiscount) {
            return new Item(
                    itemId,
                    version,
                    productId,
                    productName,
                    quantity,
                    unitPrice,
                    totalAmount,
                    itemDiscount,
                    totalAmount - itemDiscount);
        }
    }

    public record Quote(
            List<Item> items,
            Long totalAmount,
            String couponId,
            Long discountAmount,
            Long payableAmount) {}

    public record GroupResponse(
            String groupNumber,
            OrderStatus status,
            Long totalAmount,
            Long discountAmount,
            Long payableAmount,
            String couponId,
            Instant expiresAt,
            Instant processingExpiresAt,
            List<OrderResponse> orders,
            Long paymentId) {}

    public record Creation(GroupResponse group, boolean created) {}

    private final PaymentGroupCheckoutService checkout;
    private final PaymentGroupLifecycleService lifecycle;

    public PaymentGroupService(
            PaymentGroupCheckoutService checkout, PaymentGroupLifecycleService lifecycle) {
        this.checkout = checkout;
        this.lifecycle = lifecycle;
    }

    public Quote preview(String memberId, List<Selection> selections) {
        return preview(memberId, selections, null);
    }

    public Quote preview(String memberId, List<Selection> selections, String couponId) {
        return checkout.preview(memberId, selections, couponId);
    }

    public CouponPreviewService.Preview previewSingle(
            String memberId, String couponId, long productId, long totalAmount) {
        return checkout.previewSingle(memberId, couponId, productId, totalAmount);
    }

    public Creation create(
            String memberId,
            List<Selection> selections,
            String buyerName,
            String buyerPhone,
            long expectedTotalAmount,
            String idempotencyKey) {
        return create(
                memberId,
                selections,
                buyerName,
                buyerPhone,
                expectedTotalAmount,
                null,
                idempotencyKey);
    }

    public Creation create(
            String memberId,
            List<Selection> selections,
            String buyerName,
            String buyerPhone,
            long expectedTotalAmount,
            String couponId,
            String idempotencyKey) {
        validateKey(idempotencyKey);
        return checkout.create(
                memberId,
                selections,
                buyerName,
                buyerPhone,
                expectedTotalAmount,
                couponId,
                idempotencyKey);
    }

    public PaymentGroup bindSingle(Order order, String requestKey, Long sourceVersion) {
        return bindSingle(order, requestKey, sourceVersion, null, 0L);
    }

    public PaymentGroup bindSingle(
            Order order,
            String requestKey,
            Long sourceVersion,
            String couponId,
            long discountAmount) {
        return checkout.bindSingle(order, requestKey, sourceVersion, couponId, discountAmount);
    }

    public GroupResponse get(String memberId, String groupNumber) {
        return checkout.get(memberId, groupNumber);
    }

    public Optional<GroupResponse> active(String memberId) {
        return checkout.active(memberId);
    }

    public void cancel(String memberId, String groupNumber) {
        lifecycle.cancel(memberId, groupNumber);
    }

    public boolean processPaymentDeadlineIfDue(Long groupId) {
        return lifecycle.processPaymentDeadlineIfDue(groupId);
    }

    private static void validateKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw error(ErrorCode.INVALID_REQUEST, "멱등키는 1~64자여야 합니다.");
        }
    }

    private static BusinessException error(ErrorCode code, String message) {
        return new BusinessException(code, message);
    }
}
