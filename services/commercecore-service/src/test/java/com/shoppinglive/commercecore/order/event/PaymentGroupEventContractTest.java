package com.shoppinglive.commercecore.order.event;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.shoppinglive.commercecore.coupon.dto.CouponDisplaySnapshot;
import com.shoppinglive.commercecore.coupon.event.CouponDisplayEventPublisher;
import com.shoppinglive.commercecore.coupon.service.CouponClaimService.MemberCoupon;
import com.shoppinglive.commercecore.coupon.service.CouponSnapshotService;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.outbox.EventOutbox;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentGroupEventContractTest {
    @Test
    @DisplayName("발행자가 생성한 7종의 실제 JSON을 상품 ID·수량·쿠폰 ID·할인액과 함께 계약 검증 표본으로 저장한다")
    void exportsPublisherEnvelopesForEveryNotificationEvent() throws Exception {
        var mapper =
                new ObjectMapper()
                        .findAndRegisterModules()
                        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        var outbox = mock(EventOutbox.class);
        var groups =
                mock(com.shoppinglive.commercecore.order.repository.PaymentGroupRepository.class);
        var orders = mock(com.shoppinglive.commercecore.order.repository.OrderJpaRepository.class);
        var group = mock(com.shoppinglive.commercecore.order.entity.PaymentGroup.class);
        String number = "PG-00000000-0000-4000-8000-000000000001";
        String member = "11111111-1111-4111-8111-111111111111";
        Instant now = Instant.parse("2026-10-17T00:00:00Z");
        when(group.getGroupNumber()).thenReturn(number);
        when(group.getMemberId()).thenReturn(member);
        when(group.getExpiresAt()).thenReturn(now.plusSeconds(900));
        when(group.getCouponId()).thenReturn("33333333-3333-4333-8333-333333333333");
        when(group.getDiscountAmount()).thenReturn(1000L);
        when(groups.findById(101L)).thenReturn(java.util.Optional.of(group));
        // 상품 ID 사본이 없던 이전 주문(ORDER-B)도 계약에 맞는지 함께 확인한다.
        var items =
                List.of(
                        item("ORDER-A", "상품 A", 19000L, 501L, 3),
                        item("ORDER-B", "상품 B", 5000L, null, 1));
        when(orders.findByPaymentGroupIdOrderByIdAsc(101L)).thenReturn(items);
        var directory = Path.of("build/contract-samples");
        Files.createDirectories(directory);
        doAnswer(
                        call -> {
                            EventEnvelope<?> event = call.getArgument(1);
                            String contract;
                            if (event.eventType().equals("CouponIssued")) {
                                contract = "commerce-coupon-info.yaml";
                            } else {
                                contract = "commerce-payment-group.yaml";
                            }
                            mapper.writeValue(
                                    directory.resolve(event.eventType() + ".json").toFile(),
                                    Map.of(
                                            "contract",
                                            contract,
                                            "message",
                                            event.eventType(),
                                            "payload",
                                            event));
                            assertThat(event.aggregateId()).isNotBlank();
                            if (contract.equals("commerce-payment-group.yaml")) {
                                @SuppressWarnings("unchecked")
                                var payload = (Map<String, Object>) event.payload();
                                assertThat(payload)
                                        .containsEntry(
                                                "couponId", "33333333-3333-4333-8333-333333333333")
                                        .containsEntry("discountAmount", 1000L);
                                @SuppressWarnings("unchecked")
                                var lines = (List<Map<String, Object>>) payload.get("orders");
                                assertThat(lines.get(0))
                                        .containsEntry("productId", 501L)
                                        .containsEntry("quantity", 3);
                                assertThat(lines.get(1))
                                        .containsEntry("productId", null)
                                        .containsEntry("quantity", 1);
                            }
                            return null;
                        })
                .when(outbox)
                .append(anyString(), any());
        var publisher = new PaymentGroupEventPublisher(groups, orders, outbox);
        publisher.publish("PaymentGroupCreated", 101L, Map.of());
        publisher.publish(
                "PaymentSucceeded", 101L, Map.of("paymentId", 201L, "paidAmount", 24000L));
        publisher.publish(
                "PaymentFailed",
                101L,
                Map.of("paymentId", 201L, "attemptedAmount", 24000L, "failureCode", "REJECTED"));
        publisher.publish("OrderCancelled", 101L, Map.of("cancelledAmount", 24000L));
        publisher.publish("OrderExpired", 101L, Map.of("expiredAmount", 24000L));
        publisher.refunded(101L, 301L, 19000L, 19000L);
        var snapshots = mock(CouponSnapshotService.class);
        when(snapshots.get("coupon"))
                .thenReturn(
                        new CouponDisplaySnapshot(
                                "coupon",
                                1,
                                "할인 쿠폰",
                                1000,
                                List.of(501L),
                                now.minusSeconds(60),
                                now.plusSeconds(1800),
                                now.plusSeconds(3600),
                                false));
        new CouponDisplayEventPublisher(snapshots, outbox)
                .issued(
                        member,
                        new MemberCoupon(
                                "22222222-2222-4222-8222-222222222222",
                                "coupon",
                                "할인 쿠폰",
                                1000,
                                "AVAILABLE",
                                now,
                                now.plusSeconds(3600)));
        verify(outbox, times(6)).append(eq(PaymentGroupEventPublisher.TOPIC), any());
        verify(outbox).append(eq("commerce.coupon-info.v1"), any());
    }

    @Test
    @DisplayName("쿠폰 없이 결제한 묶음은 couponId를 null, discountAmount를 0으로 발행한다")
    void publishesCouponFreeGroupWithNullCouponAndZeroDiscount() {
        var outbox = mock(EventOutbox.class);
        var groups =
                mock(com.shoppinglive.commercecore.order.repository.PaymentGroupRepository.class);
        var orders = mock(com.shoppinglive.commercecore.order.repository.OrderJpaRepository.class);
        var group = mock(com.shoppinglive.commercecore.order.entity.PaymentGroup.class);
        when(group.getGroupNumber()).thenReturn("PG-00000000-0000-4000-8000-000000000002");
        when(group.getMemberId()).thenReturn("11111111-1111-4111-8111-111111111111");
        when(group.getExpiresAt()).thenReturn(Instant.parse("2026-10-17T00:15:00Z"));
        when(group.getCouponId()).thenReturn(null);
        when(group.getDiscountAmount()).thenReturn(0L);
        when(groups.findById(102L)).thenReturn(java.util.Optional.of(group));
        var line = item("ORDER-C", "상품 C", 7000L, 502L, 2);
        when(orders.findByPaymentGroupIdOrderByIdAsc(102L)).thenReturn(List.of(line));

        new PaymentGroupEventPublisher(groups, orders, outbox)
                .publish("PaymentSucceeded", 102L, Map.of("paymentId", 202L, "paidAmount", 7000L));

        var captor = org.mockito.ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(PaymentGroupEventPublisher.TOPIC), captor.capture());
        @SuppressWarnings("unchecked")
        var payload = (Map<String, Object>) captor.getValue().payload();
        assertThat(payload).containsEntry("couponId", null).containsEntry("discountAmount", 0L);
    }

    private com.shoppinglive.commercecore.order.entity.Order item(
            String number, String product, long amount, Long productId, int quantity) {
        var item = mock(com.shoppinglive.commercecore.order.entity.Order.class);
        when(item.getOrderNumber()).thenReturn(number);
        when(item.getProductNameSnapshot()).thenReturn(product);
        when(item.getPayableAmount()).thenReturn(amount);
        when(item.getProductIdSnapshot()).thenReturn(productId);
        when(item.getQuantity()).thenReturn(quantity);
        return item;
    }
}
