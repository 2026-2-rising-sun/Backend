package com.shoppinglive.commercecore.order.event;

import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shoppinglive.commercecore.coupon.service.CouponRedemptionService;
import com.shoppinglive.commercecore.order.dto.OrderRefund;
import com.shoppinglive.commercecore.order.dto.SellerAmount;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.OrderItem;
import com.shoppinglive.commercecore.sku.dto.SkuOwner;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.commercecore.support.ContractSamples;
import com.shoppinglive.common.outbox.EventOutbox;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class OrderEventContractTest {
    private static final Instant NOW = Instant.parse("2026-12-18T03:00:00Z");
    private static final UUID SELLER_ID = UUID.randomUUID();
    private static final String MEMBER_COUPON_ID = UUID.randomUUID().toString();

    private final EventOutbox eventOutbox = mock(EventOutbox.class);

    @Test
    @DisplayName("주문 상태마다 저장하는 봉투를 계약 검사 표본으로 저장한다")
    void writesOrderSamples() throws Exception {
        SkuService skuService = mock(SkuService.class);
        when(skuService.getOwners(anyList()))
                .thenReturn(Map.of(505L, new SkuOwner(505, 501, SELLER_ID)));
        CouponRedemptionService coupons = mock(CouponRedemptionService.class);
        when(coupons.getCouponIds(anyList()))
                .thenReturn(Map.of(MEMBER_COUPON_ID, UUID.randomUUID().toString()));
        OrderEventOutbox outbox = new OrderEventOutbox(eventOutbox, skuService, coupons);

        // 승인을 요청한 뒤 결제가 확정되고 일부 환불된 주문
        Order paid = processingOrder(9001, NOW.plusSeconds(600));
        List<OrderItem> paidItems = List.of(item(9001, 70001));
        outbox.recordPaymentStarted(paid, paidItems, NOW);
        paid.pay(NOW.plusSeconds(3));
        outbox.recordPaid(paid, paidItems, NOW.plusSeconds(3));
        outbox.recordRefunded(
                paid,
                paidItems,
                new OrderRefund(
                        1,
                        25000,
                        0,
                        NOW.plusSeconds(60),
                        List.of(new OrderRefund.Item(70001, 1, 25000, false))));

        // 결제 기한 안에 거절돼 다시 결제할 수 있는 주문
        Order declined = processingOrder(9002, NOW.plusSeconds(600));
        declined.declineApproval(NOW.plusSeconds(3));
        outbox.recordPaymentDeclined(
                declined, List.of(item(9002, 70002)), "REJECT_CARD_PAYMENT", NOW.plusSeconds(3));

        // 결제하지 않고 기한이 지난 주문
        Order expired = processingOrder(9003, NOW.plusSeconds(1));
        expired.expireIfDue(NOW.plusSeconds(400));
        outbox.recordExpired(expired, List.of(item(9003, 70003)), NOW.plusSeconds(400));

        ContractSamples.write(
                eventOutbox,
                "commerce.orders.v1",
                "commerce-orders.yaml",
                "OrderPaymentStarted",
                "OrderPaid",
                "OrderRefunded",
                "OrderPaymentDeclined",
                "OrderExpired");
    }

    @Test
    @DisplayName("결과를 모른 채 만료한 주문의 환불 요청 봉투를 계약 검사 표본으로 저장한다")
    void writesCompensationSample() throws Exception {
        Order order = processingOrder(9004, NOW.plusSeconds(1));
        order.expireIfDue(NOW.plusSeconds(400));

        new PaymentCompensationOutbox(eventOutbox)
                .record(
                        order,
                        List.of(new SellerAmount(SELLER_ID, order.paymentAmount())),
                        NOW.plusSeconds(400));

        ContractSamples.write(
                eventOutbox,
                "commerce.refund.requests.v1",
                "commerce-refund-requests.yaml",
                "RefundRequested");
    }

    private static Order processingOrder(long orderId, Instant paymentDeadline) {
        Order order = Order.create(UUID.randomUUID(), "key-" + orderId, false, NOW);
        // ID는 DB가 채우므로 직접 넣는다.
        ReflectionTestUtils.setField(order, "id", orderId);
        order.updateAmounts(List.of(item(orderId, 0)), 1, NOW);
        order.startPayment(NOW, paymentDeadline);
        order.startApproval(NOW, NOW.plusSeconds(300));
        return order;
    }

    private static OrderItem item(long orderId, long orderItemId) {
        OrderItem item =
                OrderItem.create(orderId, 505, 1, "가을 니트", "아이보리 / M", 2, MEMBER_COUPON_ID, NOW);
        ReflectionTestUtils.setField(item, "id", orderItemId);
        item.applyPrice(25000, 5000, NOW);
        return item;
    }
}
