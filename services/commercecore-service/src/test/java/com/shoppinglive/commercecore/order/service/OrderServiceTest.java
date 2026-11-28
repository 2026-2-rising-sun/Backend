package com.shoppinglive.commercecore.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.entity.PaymentGroup;
import com.shoppinglive.commercecore.order.exception.OrderCannotBeCancelledException;
import com.shoppinglive.commercecore.order.exception.OrderNotFoundException;
import com.shoppinglive.commercecore.order.repository.OrderJpaRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock private OrderJpaRepository orderRepository;

    @Mock private com.shoppinglive.commercecore.sku.service.SkuService skuService;

    @Mock private PaymentGroupService paymentGroups;

    @InjectMocks private OrderService orderService;

    private Order sampleOrder() {
        return new Order(
                "OD-20260920-000001",
                10L,
                2,
                5_000L,
                "홍길동",
                "010-1234-5678",
                "11111111-1111-4111-8111-111111111111",
                "테스트 상품",
                null,
                Instant.parse("2026-09-20T15:00:00Z"));
    }

    // ----- loadOrderAfterDeadlineCheck (주문 3) -----

    @Test
    @DisplayName("주문번호가 존재하고 회원이 일치하면 주문을 반환한다")
    void returnsOrderForMatchingNumberAndMember() {
        Order order = sampleOrder();
        given(
                        orderRepository.findByOrderNumberAndMemberId(
                                "OD-20260920-000001", "11111111-1111-4111-8111-111111111111"))
                .willReturn(Optional.of(order));

        Order result =
                orderService.loadOrderAfterDeadlineCheck(
                        "OD-20260920-000001", "11111111-1111-4111-8111-111111111111");

        assertThat(result).isSameAs(order);
    }

    @Test
    @DisplayName("결제 그룹이 있는 주문은 기한을 처리한 뒤 다시 조회한 주문을 반환한다")
    void returnsReloadedOrderAfterProcessingPaymentDeadline() {
        Order original = sampleOrder();
        Order reloaded = sampleOrder();
        PaymentGroup group = mock(PaymentGroup.class);
        given(group.getId()).willReturn(42L);
        original.attachGroup(group, null);

        String orderNumber = original.getOrderNumber();
        String memberId = original.getMemberId();
        given(orderRepository.findByOrderNumberAndMemberId(orderNumber, memberId))
                .willReturn(Optional.of(original), Optional.of(reloaded));

        Order result = orderService.loadOrderAfterDeadlineCheck(orderNumber, memberId);

        var calls = inOrder(orderRepository, paymentGroups);
        calls.verify(orderRepository).findByOrderNumberAndMemberId(orderNumber, memberId);
        calls.verify(paymentGroups).processPaymentDeadlineIfDue(42L);
        calls.verify(orderRepository).findByOrderNumberAndMemberId(orderNumber, memberId);
        assertThat(result).isSameAs(reloaded);
    }

    @Test
    @DisplayName("주문번호가 없으면 OrderNotFoundException을 던진다")
    void rejectsMissingOrderNumberWithOrderNotFound() {
        given(
                        orderRepository.findByOrderNumberAndMemberId(
                                "OD-NOT-EXIST", "11111111-1111-4111-8111-111111111111"))
                .willReturn(Optional.empty());

        assertThatThrownBy(
                        () ->
                                orderService.loadOrderAfterDeadlineCheck(
                                        "OD-NOT-EXIST", "11111111-1111-4111-8111-111111111111"))
                .isInstanceOf(OrderNotFoundException.class);
    }

    @Test
    @DisplayName("타인 주문은 OrderNotFoundException으로 숨긴다")
    void hidesAnotherMembersOrderWithOrderNotFound() {
        given(
                        orderRepository.findByOrderNumberAndMemberId(
                                "OD-20260920-000001", "22222222-2222-4222-8222-222222222222"))
                .willReturn(Optional.empty());

        assertThatThrownBy(
                        () ->
                                orderService.loadOrderAfterDeadlineCheck(
                                        "OD-20260920-000001",
                                        "22222222-2222-4222-8222-222222222222"))
                .isInstanceOf(OrderNotFoundException.class);
    }

    @Test
    @DisplayName("회원이 null이면 OrderNotFoundException을 던진다")
    void rejectsNullMemberWithOrderNotFound() {
        given(orderRepository.findByOrderNumberAndMemberId("OD-20260920-000001", null))
                .willReturn(Optional.empty());

        assertThatThrownBy(
                        () -> orderService.loadOrderAfterDeadlineCheck("OD-20260920-000001", null))
                .isInstanceOf(OrderNotFoundException.class);
    }

    // ----- cancelBeforePayment (주문 4) -----

    @Test
    @DisplayName("결제 전 취소가 성공하면 주문 취소와 예약 재고 복구를 수행한다")
    void cancelsPendingOrderAndRestoresReservedStock() {
        Order order = sampleOrder();
        given(
                        orderRepository.findByOrderNumberAndMemberId(
                                "OD-20260920-000001", "11111111-1111-4111-8111-111111111111"))
                .willReturn(Optional.of(order));
        given(orderRepository.cancelOrder(order.getId())).willReturn(1);

        orderService.cancelBeforePayment(
                "OD-20260920-000001", "11111111-1111-4111-8111-111111111111");

        verify(orderRepository).cancelOrder(order.getId());
        verify(skuService).release(order.getSalesInfoId(), order.getQuantity());
    }

    @Test
    @DisplayName("타인의 주문 취소는 OrderNotFoundException으로 거절한다")
    void rejectsCancellationByAnotherMemberWithOrderNotFound() {
        given(
                        orderRepository.findByOrderNumberAndMemberId(
                                "OD-20260920-000001", "22222222-2222-4222-8222-222222222222"))
                .willReturn(Optional.empty());

        assertThatThrownBy(
                        () ->
                                orderService.cancelBeforePayment(
                                        "OD-20260920-000001",
                                        "22222222-2222-4222-8222-222222222222"))
                .isInstanceOf(OrderNotFoundException.class);
    }

    @Test
    @DisplayName("취소 상태 전이에 실패하면 OrderCannotBeCancelledException을 던진다")
    void rejectsCancellationWhenStateTransitionFails() {
        Order order = sampleOrder();
        given(
                        orderRepository.findByOrderNumberAndMemberId(
                                "OD-20260920-000001", "11111111-1111-4111-8111-111111111111"))
                .willReturn(Optional.of(order));
        given(orderRepository.cancelOrder(order.getId())).willReturn(0);

        assertThatThrownBy(
                        () ->
                                orderService.cancelBeforePayment(
                                        "OD-20260920-000001",
                                        "11111111-1111-4111-8111-111111111111"))
                .isInstanceOf(OrderCannotBeCancelledException.class);
    }

    @Test
    @DisplayName("취소 시 재고 복구에 실패하면 IllegalStateException을 던진다")
    void failsCancellationWhenStockCannotBeRestored() {
        Order order = sampleOrder();
        given(
                        orderRepository.findByOrderNumberAndMemberId(
                                "OD-20260920-000001", "11111111-1111-4111-8111-111111111111"))
                .willReturn(Optional.of(order));
        given(orderRepository.cancelOrder(order.getId())).willReturn(1);
        doThrow(new IllegalStateException("예약 재고 복원에 실패했습니다."))
                .when(skuService)
                .release(order.getSalesInfoId(), order.getQuantity());

        assertThatThrownBy(
                        () ->
                                orderService.cancelBeforePayment(
                                        "OD-20260920-000001",
                                        "11111111-1111-4111-8111-111111111111"))
                .isInstanceOf(IllegalStateException.class);
    }
}
