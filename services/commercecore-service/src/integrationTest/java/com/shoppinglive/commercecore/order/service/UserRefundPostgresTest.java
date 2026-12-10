package com.shoppinglive.commercecore.order.service;

import static com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shoppinglive.commercecore.coupon.service.CouponReservationService;
import com.shoppinglive.commercecore.order.dto.CreateOrderSheetRequest;
import com.shoppinglive.commercecore.payment.dto.*;
import com.shoppinglive.commercecore.payment.relay.*;
import com.shoppinglive.commercecore.payment.service.*;
import com.shoppinglive.common.core.BusinessException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.bean.override.mockito.*;

class UserRefundPostgresTest extends RefundResultPostgresSupport {
    @MockitoSpyBean CouponReservationService coupons;

    @Test
    @DisplayName("부분 수량은 할인 전 단가부터 환불하고 전수량 성공 때만 쿠폰을 복원한다")
    void restoresCouponOnlyAfterAllQuantitiesAreRefunded() throws Exception {
        String groupNumber = createPaidOrder(COUPON);
        List<Long> amounts = new ArrayList<>();
        record RefundStep(
                String key, String before, String after, String couponStatus, int stockBefore) {}
        var steps =
                List.of(
                        new RefundStep("part-0", "PAID", "PARTIALLY_REFUNDED", "USED", 17),
                        new RefundStep(
                                "part-1", "PARTIALLY_REFUNDED", "PARTIALLY_REFUNDED", "USED", 18),
                        new RefundStep(
                                "part-2", "PARTIALLY_REFUNDED", "REFUNDED", "AVAILABLE", 19));
        for (var step : steps) {
            var refundRequestResult =
                    refunds.request(
                            MEMBER_A, groupNumber, step.key(), selectQuantity(groupNumber, 1));
            amounts.add(refundRequestResult.refund().refundAmount());
            writeRefundRequestSample(groupNumber, "UserRefundRequested");
            assertThat(refundRequestResult.refund().targets().getFirst().quantity()).isEqualTo(1);
            assertThat(paymentGroupStatus(groupNumber)).isEqualTo(step.before());
            assertThat(available(501)).isEqualTo(step.stockBefore());
            applySuccessToLatestRefund(groupNumber);
            assertThat(paymentGroupStatus(groupNumber)).isEqualTo(step.after());
            assertThat(couponStatus()).isEqualTo(step.couponStatus());
        }
        assertThat(amounts).containsExactly(4000L, 4000L, 2000L);
        assertThat(available(501)).isEqualTo(20);
        assertThat(queries.refundableTargets(MEMBER_A, groupNumber).getFirst().succeededQuantity())
                .isEqualTo(3);
        assertThat(
                        refunds.request(
                                        MEMBER_A,
                                        groupNumber,
                                        "part-0",
                                        selectQuantity(groupNumber, 1))
                                .created())
                .isFalse();
    }

    @Test
    @DisplayName("전체 잔여 환불은 성공과 미완료 수량을 뺀 나머지를 앞선 결과를 기다리지 않고 접수한다")
    void fullRemainingWithoutWaitingForPendingResult() throws Exception {
        String groupNumber = createPaidOrder();
        refunds.request(MEMBER_A, groupNumber, "first", selectQuantity(groupNumber, 1));
        var refundRequestResult =
                refunds.request(MEMBER_A, groupNumber, "remaining", selectAllRemaining());
        assertThat(refundRequestResult.created()).isTrue();
        assertThat(refundRequestResult.refund().targets().getFirst().quantity()).isEqualTo(2);
        assertThat(queries.refundableTargets(MEMBER_A, groupNumber).getFirst().heldQuantity())
                .isEqualTo(3);
        assertThat(queries.refundableTargets(MEMBER_A, groupNumber).getFirst().refundableQuantity())
                .isZero();
        applyRefundResult(
                refundResultEvent(
                        refundRequestIdByKey("remaining"),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString()));
        applyRefundResult(
                refundResultEvent(
                        refundRequestIdByKey("first"),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString()));
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("REFUNDED");
        assertThat(available(501)).isEqualTo(20);
    }

    @Test
    @DisplayName("확정 실패는 이전 부분환불 상태로 복귀하고 재고·쿠폰을 변경하지 않는다")
    void failedRestoresPreviousPartialState() throws Exception {
        String groupNumber = createPaidOrder(COUPON);
        refunds.request(MEMBER_A, groupNumber, "one", selectQuantity(groupNumber, 1));
        applySuccessToLatestRefund(groupNumber);
        refunds.request(MEMBER_A, groupNumber, "two", selectQuantity(groupNumber, 1));
        applyRefundResult(
                refundResultEvent(
                        latestRefundRequestId(groupNumber),
                        "FAILED",
                        1,
                        UUID.randomUUID().toString()));
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(available(501)).isEqualTo(18);
        assertThat(couponStatus()).isEqualTo("USED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM orders WHERE id=?",
                                String.class,
                                singleOrderId(groupNumber)))
                .isEqualTo("PARTIALLY_REFUNDED");
        refunds.request(MEMBER_A, groupNumber, "retry", selectQuantity(groupNumber, 2));
    }

    @Test
    @DisplayName("미확정 결과는 예약을 유지하고 역순·중복 결과는 성공 재고를 다시 복원하지 않는다")
    void unknownThenSuccessWithReverseDelivery() throws Exception {
        String groupNumber = createPaidOrder();
        refunds.request(MEMBER_A, groupNumber, "unknown", selectQuantity(groupNumber, 1));
        String executionId = UUID.randomUUID().toString();
        var unknown =
                refundResultEvent(latestRefundRequestId(groupNumber), "UNKNOWN", 1, executionId);
        applyRefundResult(unknown);
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAID");
        assertThat(queries.refundableTargets(MEMBER_A, groupNumber).getFirst().heldQuantity())
                .isEqualTo(1);
        var success =
                refundResultEvent(latestRefundRequestId(groupNumber), "SUCCEEDED", 2, executionId);
        assertThat(applyRefundResult(success)).isTrue();
        assertThat(applyRefundResult(success)).isFalse();
        assertThat(applyRefundResult(unknown)).isFalse();
        assertThat(available(501)).isEqualTo(18);
        ((ObjectNode) success.path("payload")).put("refundedAmount", 1);
        assertThatThrownBy(() -> applyRefundResult(success)).isInstanceOf(BusinessException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"paymentId", "orderRef"})
    @DisplayName("환불 결과의 주문·원결제가 저장한 요청과 다르면 요청·주문·자원 반영 없이 거절한다")
    void rejectsResultForAnotherOrderOrPayment(String field) throws Exception {
        String groupNumber = createPaidOrder();
        refunds.request(MEMBER_A, groupNumber, "mismatch", selectAllRemaining());
        var event =
                refundResultEvent(
                        latestRefundRequestId(groupNumber),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString());
        ((ObjectNode) event.path("payload")).put(field, "wrong");
        Class<? extends Exception> expected;
        if (field.equals("orderRef")) {
            expected = com.shoppinglive.common.kafka.ContractViolationException.class;
        } else {
            expected = BusinessException.class;
        }
        assertThatThrownBy(() -> applyRefundResult(event)).isInstanceOf(expected);
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAID");
        assertThat(available(501)).isEqualTo(17);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM core_refund_result_event", Long.class))
                .isZero();
    }

    @Test
    @DisplayName("요청 원문이 함께 온 옛 환불 결과도 대조 없이 저장한 요청 기준으로 반영한다")
    void appliesLegacyResultWithoutComparingEchoedRequest() throws Exception {
        String groupNumber = createPaidOrder();
        refunds.request(MEMBER_A, groupNumber, "legacy", selectQuantity(groupNumber, 1));
        String refundRequestId = latestRefundRequestId(groupNumber);
        String executionId = UUID.randomUUID().toString();
        var legacy = legacyRefundResultEvent(refundRequestId, "SUCCEEDED", 1, executionId);
        // 원문과 달라도 보지 않는다. 수량·금액은 저장한 요청(1개)으로 반영한다.
        ((ObjectNode) legacy.path("payload")).put("amount", 1).put("items", "wrong");
        var sameEvent = legacy.deepCopy();

        assertThat(applyRefundResult(legacy)).isTrue();

        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(available(501)).isEqualTo(18);
        assertThat(queries.refundableTargets(MEMBER_A, groupNumber).getFirst().succeededQuantity())
                .isEqualTo(1);
        // 같은 이벤트, 그리고 같은 결과 버전을 새 형식으로 다시 받아도 중복으로 끝난다.
        assertThat(applyRefundResult(sameEvent)).isFalse();
        assertThat(
                        applyRefundResult(
                                refundResultEventLike(
                                        legacy, refundRequestId, "SUCCEEDED", 1, executionId)))
                .isFalse();
        assertThat(available(501)).isEqualTo(18);
    }

    @Test
    @DisplayName("옛 원문 필드가 아닌 모르는 결과 필드는 계약 위반으로 거절한다")
    void rejectsUnknownResultField() throws Exception {
        String groupNumber = createPaidOrder();
        refunds.request(MEMBER_A, groupNumber, "unknown-field", selectAllRemaining());
        var event =
                refundResultEvent(
                        latestRefundRequestId(groupNumber),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString());
        ((ObjectNode) event.path("payload")).put("memo", "x");
        assertThatThrownBy(() -> applyRefundResult(event))
                .isInstanceOf(com.shoppinglive.common.kafka.ContractViolationException.class);
    }

    /** 같은 결과(resolvedAt 포함)를 새 형식·새 eventId로 다시 만든다. */
    private ObjectNode refundResultEventLike(
            ObjectNode source,
            String refundRequestId,
            String status,
            long version,
            String executionId)
            throws Exception {
        var event = refundResultEvent(refundRequestId, status, version, executionId);
        ((ObjectNode) event.path("payload"))
                .set("resolvedAt", source.path("payload").path("resolvedAt"));
        return event;
    }

    @Test
    @DisplayName("같은 키 동시 접수는 원문·요청·Outbox를 한 번만 저장한다")
    void concurrentSameKey() throws Exception {
        String groupNumber = createPaidOrder();
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<Long>> tasks = new ArrayList<>();
            for (int i = 0; i < 2; i++)
                tasks.add(
                        pool.submit(
                                () -> {
                                    gate.await();
                                    return refunds.request(
                                                    MEMBER_A,
                                                    groupNumber,
                                                    "same",
                                                    selectAllRemaining())
                                            .refund()
                                            .id();
                                }));
            assertThat(tasks.getFirst().get(20, TimeUnit.SECONDS))
                    .isEqualTo(tasks.getLast().get(20, TimeUnit.SECONDS));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM core_refund_intent", Long.class))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM event_outbox WHERE topic='commerce.refund.requests.v1'",
                                Long.class))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("Outbox 저장에 실패하면 환불 요청이 롤백되고 주문은 결제 완료 상태를 유지한다")
    void outboxFailureRollsBackIntake() {
        String groupNumber = createPaidOrder();
        tx.executeWithoutResult(
                t ->
                        doThrow(new IllegalStateException("Outbox 장애"))
                                .when(outbox)
                                .append(eq("commerce.refund.requests.v1"), any()));
        try {
            assertThatThrownBy(
                            () ->
                                    refunds.request(
                                            MEMBER_A,
                                            groupNumber,
                                            "rollback",
                                            selectAllRemaining()))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            reset(outbox);
        }
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refund_request", Long.class)).isZero();
    }

    @Test
    @DisplayName("다른 회원은 결제한 주문의 환불을 접수할 수 없다")
    void rejectsRefundForAnotherMembersOrder() {
        String groupNumber = createPaidOrderWithTwoItems();
        assertThatThrownBy(
                        () -> refunds.request(MEMBER_B, groupNumber, "owner", selectAllRemaining()))
                .isInstanceOf(BusinessException.class)
                .hasMessage("결제 묶음을 찾을 수 없습니다.");
    }

    @Test
    @DisplayName("선택한 주문 항목의 예상 환불액이 다르면 접수를 거부한다")
    void rejectsIncorrectExpectedRefundAmount() {
        String groupNumber = createPaidOrderWithTwoItems();
        long selectedOrderItemId = orderIdForSku(groupNumber, 501L);
        var incorrectAmount = selectOrderItem(selectedOrderItemId, 1, 3999L);

        assertThatThrownBy(
                        () -> refunds.request(MEMBER_A, groupNumber, "bad-amount", incorrectAmount))
                .isInstanceOf(BusinessException.class)
                .hasMessage("예상 환불 금액이 서버 계산과 다릅니다.");
    }

    @Test
    @DisplayName("부분 환불 접수는 선택한 항목만 기록하고 두 주문 항목의 결제 완료 상태를 유지한다")
    void recordsOnlySelectedRefundItemAndKeepsBothItemsPaid() {
        String groupNumber = createPaidOrderWithTwoItems();
        long selectedOrderItemId = orderIdForSku(groupNumber, 501L);
        var selection = selectOrderItem(selectedOrderItemId, 1, 4000L);

        var accepted = refunds.request(MEMBER_A, groupNumber, "selected", selection);

        assertThat(accepted.refund().targets())
                .extracting(RefundTarget::orderId)
                .containsExactly(selectedOrderItemId);
        assertThat(
                        jdbc.queryForList(
                                "SELECT status FROM orders WHERE payment_group_id=? ORDER BY sku_id",
                                String.class,
                                paymentGroupId(groupNumber)))
                .containsExactly("PAID", "PAID");
    }

    @Test
    @DisplayName("같은 환불 요청 키에 다른 수량을 보내면 거부한다")
    void rejectsDifferentQuantityForSameRefundKey() {
        String groupNumber = createPaidOrderWithTwoItems();
        long selectedOrderItemId = orderIdForSku(groupNumber, 501L);
        refunds.request(
                MEMBER_A, groupNumber, "selected", selectOrderItem(selectedOrderItemId, 1, 4000L));

        assertThatThrownBy(
                        () ->
                                refunds.request(
                                        MEMBER_A,
                                        groupNumber,
                                        "selected",
                                        selectOrderItem(selectedOrderItemId, 2, 4000L)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("같은 키의 환불 원문이 다릅니다.");
    }

    private RefundSelection selectOrderItem(long orderItemId, int quantity, long expectedAmount) {
        return new RefundSelection(
                "ITEMS",
                List.of(new RefundSelection.Item(orderItemId, quantity)),
                List.of(),
                expectedAmount);
    }

    @Test
    @DisplayName("결제 후 168시간부터 새 환불을 거절하고 기존 요청은 같은 키로 다시 조회할 수 있다")
    void refundWindowAndReplay() {
        String groupNumber = createPaidOrder();
        refunds.request(MEMBER_A, groupNumber, "old-key", selectQuantity(groupNumber, 1));
        jdbc.update(
                "UPDATE order_payment_relay SET approved_at=CURRENT_TIMESTAMP-INTERVAL '168 hours' WHERE payment_group_id=?",
                paymentGroupId(groupNumber));
        assertThat(
                        refunds.request(
                                        MEMBER_A,
                                        groupNumber,
                                        "old-key",
                                        selectQuantity(groupNumber, 1))
                                .created())
                .isFalse();
        assertThatThrownBy(
                        () ->
                                refunds.request(
                                        MEMBER_A, groupNumber, "new-key", selectAllRemaining()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("요청과 다른 성공 금액·사용자 미승인 종료·같은 버전 충돌은 상태를 바꾸지 않는다")
    void rejectsMismatchedResultTargetsAndStates() throws Exception {
        String groupNumber = createPaidOrder();
        refunds.request(MEMBER_A, groupNumber, "result-validation", selectAllRemaining());
        String refundRequestId = latestRefundRequestId(groupNumber),
                executionId = UUID.randomUUID().toString();
        var invalid = refundResultEvent(refundRequestId, "SUCCEEDED", 1, executionId);
        ((ObjectNode) invalid.path("payload")).put("refundedAmount", 1);
        assertThatThrownBy(() -> applyRefundResult(invalid)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                applyRefundResult(
                                        refundResultEvent(
                                                refundRequestId, "NO_CHARGE", 1, executionId)))
                .isInstanceOf(BusinessException.class);
        var unknown = refundResultEvent(refundRequestId, "UNKNOWN", 1, executionId);
        applyRefundResult(unknown);
        assertThatThrownBy(
                        () ->
                                applyRefundResult(
                                        refundResultEvent(
                                                refundRequestId, "SUCCEEDED", 1, executionId)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                applyRefundResult(
                                        refundResultEvent(
                                                refundRequestId,
                                                "SUCCEEDED",
                                                2,
                                                UUID.randomUUID().toString())))
                .isInstanceOf(BusinessException.class);
        var success = refundResultEvent(refundRequestId, "SUCCEEDED", 2, executionId);
        applyRefundResult(success);
        assertThatThrownBy(
                        () ->
                                applyRefundResult(
                                        refundResultEvent(
                                                refundRequestId, "UNKNOWN", 3, executionId)))
                .isInstanceOf(BusinessException.class);
        var repeated = refundResultEvent(refundRequestId, "SUCCEEDED", 3, executionId);
        assertThat(applyRefundResult(repeated)).isFalse();
        assertThat(available(501)).isEqualTo(20);
    }

    @Test
    @DisplayName("결과 반영 Outbox 장애는 성공·재고반환·요청상태를 롤백하고 재수신으로 한 번 복구한다")
    void resultCommitFailureIsRetryable() throws Exception {
        String groupNumber = createPaidOrder();
        refunds.request(MEMBER_A, groupNumber, "result-rollback", selectAllRemaining());
        var done =
                refundResultEvent(
                        latestRefundRequestId(groupNumber),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString());
        tx.executeWithoutResult(
                t ->
                        doThrow(new IllegalStateException("알림 Outbox 장애"))
                                .when(outbox)
                                .append(eq("commerce.payment-group.v1"), any()));
        try {
            assertThatThrownBy(() -> applyRefundResult(done))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            reset(outbox);
        }
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAID");
        assertThat(available(501)).isEqualTo(17);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM core_refund_result_event", Long.class))
                .isZero();
        applyRefundResult(done);
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("REFUNDED");
        assertThat(available(501)).isEqualTo(20);
    }

    @Test
    @DisplayName("처리 중·미확정 환불 금액은 표시 환불 가능 금액과 수량에서 빠지고 FAILED 뒤 다시 풀린다")
    void displayedAmountsExcludeHeldAndReleaseOnFailure() throws Exception {
        String groupNumber = createPaidOrder();
        String executionId = UUID.randomUUID().toString();
        refunds.request(MEMBER_A, groupNumber, "display-unknown", selectQuantity(groupNumber, 1));
        applyRefundResult(
                refundResultEvent(
                        refundRequestIdByKey("display-unknown"), "UNKNOWN", 1, executionId));
        var held = queries.refundableTargets(MEMBER_A, groupNumber).getFirst();
        assertThat(held.refundable()).isTrue();
        assertThat(held.heldQuantity()).isEqualTo(1);
        assertThat(held.refundableQuantity()).isEqualTo(2);
        assertThat(held.refundAmount()).isEqualTo(8000L);
        assertThat(held.remainingRefundableAmount()).isEqualTo(8000L);
        applyRefundResult(
                refundResultEvent(
                        refundRequestIdByKey("display-unknown"), "FAILED", 2, executionId));
        var released = queries.refundableTargets(MEMBER_A, groupNumber).getFirst();
        assertThat(released.heldQuantity()).isZero();
        assertThat(released.refundableQuantity()).isEqualTo(3);
        assertThat(released.refundAmount()).isEqualTo(12000L);
        assertThat(released.remainingRefundableAmount()).isEqualTo(12000L);
    }

    @Test
    @DisplayName("쿠폰 주문에서 표시 환불 가능 금액은 전체 환불이 접수하는 금액과 같다")
    void displayedAmountMatchesAcceptedAmountWithCoupon() throws Exception {
        String groupNumber = createPaidOrder(COUPON);
        refunds.request(MEMBER_A, groupNumber, "coupon-one", selectQuantity(groupNumber, 1));
        var shown = queries.refundableTargets(MEMBER_A, groupNumber).getFirst();
        assertThat(shown.refundAmount()).isEqualTo(6000L);
        assertThat(shown.remainingRefundableAmount()).isEqualTo(6000L);
        assertThat(
                        refunds.request(MEMBER_A, groupNumber, "coupon-rest", selectAllRemaining())
                                .refund()
                                .refundAmount())
                .isEqualTo(shown.refundAmount());
    }

    @Test
    @DisplayName("다른 항목의 미확정 환불이 있어도 같은 항목의 남은 수량을 앞선 결과 없이 접수하고 수량 한도를 지킨다")
    void otherItemAndSameItemRemainingAreNotBlocked() throws Exception {
        String groupNumber = createPaidOrderWithTwoItems();
        long firstOrderId = orderIdForSku(groupNumber, 501L);
        long secondOrderId = orderIdForSku(groupNumber, 502L);
        var other =
                new RefundSelection(
                        "ITEMS",
                        List.of(new RefundSelection.Item(secondOrderId, 1)),
                        List.of(),
                        3000L);
        refunds.request(MEMBER_A, groupNumber, "other-unknown", other);
        applyRefundResult(
                refundResultEvent(
                        refundRequestIdByKey("other-unknown"),
                        "UNKNOWN",
                        1,
                        UUID.randomUUID().toString()));
        var one =
                new RefundSelection(
                        "ITEMS",
                        List.of(new RefundSelection.Item(firstOrderId, 1)),
                        List.of(),
                        4000L);
        assertThat(refunds.request(MEMBER_A, groupNumber, "same-one", one).created()).isTrue();
        assertThat(refunds.request(MEMBER_A, groupNumber, "same-rest", one).created()).isTrue();
        assertThatThrownBy(() -> refunds.request(MEMBER_A, groupNumber, "same-over", one))
                .isInstanceOf(BusinessException.class);
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAID");
        var sku501 =
                queries.refundableTargets(MEMBER_A, groupNumber).stream()
                        .filter(t -> t.orderId() == firstOrderId)
                        .findFirst()
                        .orElseThrow();
        assertThat(sku501.heldQuantity()).isEqualTo(2);
        assertThat(sku501.refundableQuantity()).isZero();
    }

    @Test
    @DisplayName("서로 다른 키의 동시 부분환불은 수량 한도를 넘지 않고 나머지는 거절한다")
    void concurrentDifferentKeysRespectQuantityLimit() throws Exception {
        String groupNumber = createPaidOrder();
        var selection = selectQuantity(groupNumber, 2);
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<Boolean>> calls = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                String key = "parallel-" + i;
                calls.add(
                        pool.submit(
                                () -> {
                                    gate.await();
                                    try {
                                        refunds.request(MEMBER_A, groupNumber, key, selection);
                                        return true;
                                    } catch (BusinessException conflict) {
                                        return false;
                                    }
                                }));
            }
            assertThat(
                            List.of(
                                    calls.getFirst().get(20, TimeUnit.SECONDS),
                                    calls.getLast().get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM core_refund_intent", Long.class))
                .isEqualTo(1);
        assertThat(available(501)).isEqualTo(17);
    }

    @Test
    @DisplayName("사용자 환불 성공의 기존 알림은 중복 결과에서도 한 번 유지한다")
    void userRefundKeepsNotification() throws Exception {
        String groupNumber = createPaidOrder();
        refunds.request(MEMBER_A, groupNumber, "user-notification", selectAllRemaining());
        var done =
                refundResultEvent(
                        latestRefundRequestId(groupNumber),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString());
        applyRefundResult(done);
        applyRefundResult(done);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM event_outbox WHERE event_type='RefundCompleted'",
                                Long.class))
                .isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "late-7001",
                "a",
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
            })
    @DisplayName("계약상 허용된 저장 요청 ID는 UUID가 아니어도 결과를 한 번 적용한다")
    void acceptsContractRequestIdsAndDuplicate(String allowed) throws Exception {
        String groupNumber = createPaidOrder();
        refunds.request(MEMBER_A, groupNumber, "allowed-id", selectAllRemaining());
        replaceStoredRequestId(groupNumber, allowed);
        var done = refundResultEvent(allowed, "SUCCEEDED", 1, UUID.randomUUID().toString());
        assertThat(applyRefundResult(done)).isTrue();
        assertThat(applyRefundResult(done)).isFalse();
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("REFUNDED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(queries.list(MEMBER_A, groupNumber).getFirst().refundRequestId())
                .isEqualTo(allowed);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"\"",
                "\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\"",
                "\"white space\"",
                "\"!\"",
                "1",
                "null"
            })
    @DisplayName("빈값·65자·공백·허용외문자·비문자열 요청 ID는 원문 조회 전에 거절한다")
    void rejectsInvalidContractRequestIds(String idJson) throws Exception {
        String groupNumber = createPaidOrder();
        refunds.request(MEMBER_A, groupNumber, "invalid-id", selectAllRemaining());
        var done =
                refundResultEvent(
                        latestRefundRequestId(groupNumber),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString());
        ((ObjectNode) done.path("payload")).set("refundRequestId", mapper.readTree(idJson));
        assertThatThrownBy(() -> applyRefundResult(done))
                .isInstanceOf(com.shoppinglive.common.kafka.ContractViolationException.class)
                .hasMessageContaining("환불 요청 ID");
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAID");
        assertThat(available(501)).isEqualTo(17);
    }

    @Test
    @DisplayName("다른 항목의 동시 환불은 서로 막지 않고 두 항목의 금액 합계는 실결제액과 같다")
    void concurrentDifferentItemsBothAccepted() throws Exception {
        String groupNumber = createPaidOrderWithTwoItems();
        var one =
                new RefundSelection(
                        "ITEMS",
                        List.of(new RefundSelection.Item(orderIdForSku(groupNumber, 501L), 2)),
                        List.of(),
                        null);
        var two =
                new RefundSelection(
                        "ITEMS",
                        List.of(new RefundSelection.Item(orderIdForSku(groupNumber, 502L), 1)),
                        List.of(),
                        null);
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var firstItemRefund =
                    pool.submit(
                            () -> {
                                gate.await();
                                return refunds.request(MEMBER_A, groupNumber, "item-a", one)
                                        .created();
                            });
            var secondItemRefund =
                    pool.submit(
                            () -> {
                                gate.await();
                                return refunds.request(MEMBER_A, groupNumber, "item-b", two)
                                        .created();
                            });
            assertThat(firstItemRefund.get(20, TimeUnit.SECONDS)).isTrue();
            assertThat(secondItemRefund.get(20, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COALESCE(SUM(refund_amount),0) FROM refund_request WHERE payment_group_id=?",
                                Long.class,
                                paymentGroupId(groupNumber)))
                .isEqualTo(11000L);
    }

    @Test
    @DisplayName("동시 부분환불과 전체 잔여 환불의 금액 합계는 실결제액을 넘지 않는다")
    void concurrentAmountNeverExceedsPaid() throws Exception {
        String groupNumber = createPaidOrder(COUPON);
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<Boolean>> calls = new ArrayList<>();
            calls.add(
                    pool.submit(
                            () -> {
                                gate.await();
                                try {
                                    refunds.request(
                                            MEMBER_A,
                                            groupNumber,
                                            "amount-a",
                                            selectQuantity(groupNumber, 1));
                                    return true;
                                } catch (BusinessException conflict) {
                                    return false;
                                }
                            }));
            calls.add(
                    pool.submit(
                            () -> {
                                gate.await();
                                try {
                                    refunds.request(
                                            MEMBER_A,
                                            groupNumber,
                                            "amount-b",
                                            selectAllRemaining());
                                    return true;
                                } catch (BusinessException conflict) {
                                    return false;
                                }
                            }));
            for (var call : calls) call.get(20, TimeUnit.SECONDS);
        }
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COALESCE(SUM(refund_amount),0) FROM refund_request WHERE payment_group_id=?",
                                Long.class,
                                paymentGroupId(groupNumber)))
                .isEqualTo(10000L);
        assertThat(queries.refundableTargets(MEMBER_A, groupNumber).getFirst().refundableQuantity())
                .isZero();
    }

    @Test
    @DisplayName("같은 키 재전송은 같은 환불을 돌려주고 내용이 다르면 거절한다")
    void sameKeyReplaysOrRejectsDifferentContent() {
        String groupNumber = createPaidOrder();
        var first =
                refunds.request(MEMBER_A, groupNumber, "same-key", selectQuantity(groupNumber, 1));
        var replay =
                refunds.request(MEMBER_A, groupNumber, "same-key", selectQuantity(groupNumber, 1));
        assertThat(replay.created()).isFalse();
        assertThat(replay.refund().id()).isEqualTo(first.refund().id());
        assertThatThrownBy(
                        () ->
                                refunds.request(
                                        MEMBER_A,
                                        groupNumber,
                                        "same-key",
                                        selectQuantity(groupNumber, 2)))
                .isInstanceOf(BusinessException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refund_request", Long.class))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("미확정 금액은 확정 전까지 한도를 점유하고 확정 실패 뒤 같은 수량을 다시 환불할 수 있다")
    void unknownHoldsAmountUntilFailed() throws Exception {
        String groupNumber = createPaidOrder(COUPON);
        String executionId = UUID.randomUUID().toString();
        refunds.request(MEMBER_A, groupNumber, "unknown-one", selectQuantity(groupNumber, 1));
        applyRefundResult(
                refundResultEvent(refundRequestIdByKey("unknown-one"), "UNKNOWN", 1, executionId));
        var rest = refunds.request(MEMBER_A, groupNumber, "rest", selectAllRemaining());
        assertThat(rest.refund().refundAmount()).isEqualTo(6000L);
        assertThat(queries.refundableTargets(MEMBER_A, groupNumber).getFirst().refundableQuantity())
                .isZero();
        assertThatThrownBy(
                        () ->
                                refunds.request(
                                        MEMBER_A,
                                        groupNumber,
                                        "over",
                                        selectQuantity(groupNumber, 1)))
                .isInstanceOf(BusinessException.class);
        applyRefundResult(
                refundResultEvent(refundRequestIdByKey("unknown-one"), "FAILED", 2, executionId));
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAID");
        var target = queries.refundableTargets(MEMBER_A, groupNumber).getFirst();
        assertThat(target.refundableQuantity()).isEqualTo(1);
        assertThat(target.remainingRefundableAmount()).isEqualTo(4000L);
        assertThat(available(501)).isEqualTo(17);
    }

    @Test
    @DisplayName("역순·중복 성공 결과도 재고는 수량당 한 번, 쿠폰은 누적 전량 때 한 번만 복원하고 금액 합계는 실결제액과 같다")
    void reverseAndDuplicateSuccessRestoreOnce() throws Exception {
        String groupNumber = createPaidOrder(COUPON);
        refunds.request(MEMBER_A, groupNumber, "one", selectQuantity(groupNumber, 1));
        refunds.request(MEMBER_A, groupNumber, "two", selectQuantity(groupNumber, 2));
        var one =
                refundResultEvent(
                        refundRequestIdByKey("one"), "SUCCEEDED", 1, UUID.randomUUID().toString());
        var two =
                refundResultEvent(
                        refundRequestIdByKey("two"), "SUCCEEDED", 1, UUID.randomUUID().toString());
        clearInvocations(coupons);
        applyRefundResult(two);
        applyRefundResult(two);
        applyRefundResult(one);
        applyRefundResult(one);
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("REFUNDED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
        verify(coupons, times(1)).restoreForOrder(MEMBER_A, COUPON, paymentGroupId(groupNumber));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COALESCE(SUM(refund_amount),0) FROM refund_request WHERE payment_group_id=? AND status='SUCCESS'",
                                Long.class,
                                paymentGroupId(groupNumber)))
                .isEqualTo(10000L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUCCEEDED", "FAILED"})
    @DisplayName("이미 CANCEL_PENDING인 기존 데이터는 마이그레이션 없이 결과 반영이 끝나고 새 접수는 그동안 거절한다")
    void legacyCancelPendingSettlesWithoutMigration(String status) throws Exception {
        String groupNumber = createPaidOrder();
        refunds.request(MEMBER_A, groupNumber, "legacy", selectQuantity(groupNumber, 1));
        jdbc.update(
                "UPDATE orders SET status='CANCEL_PENDING' WHERE id=?", singleOrderId(groupNumber));
        jdbc.update(
                "UPDATE payment_group SET status='CANCEL_PENDING' WHERE id=?",
                paymentGroupId(groupNumber));
        assertThatThrownBy(
                        () ->
                                refunds.request(
                                        MEMBER_A,
                                        groupNumber,
                                        "blocked",
                                        selectQuantity(groupNumber, 1)))
                .isInstanceOf(BusinessException.class);
        applyRefundResult(
                refundResultEvent(
                        refundRequestIdByKey("legacy"), status, 1, UUID.randomUUID().toString()));
        String expected;
        if (status.equals("SUCCEEDED")) {
            expected = "PARTIALLY_REFUNDED";
        } else {
            expected = "PAID";
        }
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo(expected);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM orders WHERE id=?",
                                String.class,
                                singleOrderId(groupNumber)))
                .isEqualTo(expected);
        int expectedStock;
        if (status.equals("SUCCEEDED")) {
            expectedStock = 18;
        } else {
            expectedStock = 17;
        }
        assertThat(available(501)).isEqualTo(expectedStock);
    }

    @Test
    @DisplayName("판매자별 성공 환불 누적액과 접근 범위를 유지하고 큰 페이지는 빈 목록을 반환한다")
    void sellerAmountAndVisibilityAcrossPages() throws Exception {
        String groupNumber = createPaidOrder();
        var first =
                refunds.request(
                                MEMBER_A,
                                groupNumber,
                                "seller-first",
                                selectQuantity(groupNumber, 1))
                        .refund();
        applyRefundResult(
                refundResultEvent(
                        refundRequestIdByKey("seller-first"),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString()));
        var held =
                refunds.request(
                                MEMBER_A,
                                groupNumber,
                                "seller-held",
                                selectQuantity(groupNumber, 1))
                        .refund();
        assertThat(queries.getSeller(SELLER, first.id()).cumulativeRefundAmount()).isEqualTo(4000);
        var page = queries.listSeller(SELLER, 0, 1);
        assertThat(page).hasSize(1);
        assertThat(page.getFirst()).isEqualTo(queries.getSeller(SELLER, held.id()));
        assertThat(page.getFirst().cumulativeRefundAmount()).isEqualTo(4000);
        assertThat(queries.listSeller(SELLER, 1, 1))
                .containsExactly(queries.getSeller(SELLER, first.id()));
        assertThat(queries.listSeller(SELLER, Integer.MAX_VALUE, 100)).isEmpty();
        assertThat(queries.listSeller("other", 0, 10)).isEmpty();
        assertThatThrownBy(() -> queries.getSeller("other", first.id()))
                .isInstanceOf(BusinessException.class);
    }

    void applySuccessToLatestRefund(String groupNumber) throws Exception {
        applyRefundResult(
                refundResultEvent(
                        latestRefundRequestId(groupNumber),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString()));
    }

    String refundRequestIdByKey(String key) {
        return entities.createQuery(
                        """
                select i.id from CoreRefundIntent i join RefundRequest r on r.id = i.userRefundRequestId
                where r.idempotencyKey = :key
                """,
                        String.class)
                .setParameter("key", key)
                .getSingleResult();
    }

    String createPaidOrderWithTwoItems() {
        String groupNumber =
                relay.create(
                                MEMBER_A,
                                UUID.randomUUID().toString(),
                                new RelayOrderRequest(
                                        List.of(
                                                new CreateOrderSheetRequest.Item(501L, 2),
                                                new CreateOrderSheetRequest.Item(502L, 1)),
                                        null,
                                        "구매자",
                                        "01012345678",
                                        11000L,
                                        null,
                                        null))
                        .number();
        var paymentState = relay.state(MEMBER_A, groupNumber);
        relay.recordPreparedPayment(
                deliveries.findDelivery(paymentGroupId(groupNumber), "PREPARE"),
                new Created(
                        PAYMENT_ID,
                        "CREATED",
                        groupNumber + "-1",
                        "TOSS",
                        11000,
                        paymentState.expiresAt()));
        acceptApproval(groupNumber);
        relay.applyPaymentApproval(new Approved(PAYMENT_ID, groupNumber, 11000, Instant.now()));
        return groupNumber;
    }

    long orderIdForSku(String groupNumber, long skuId) {
        return entities.createQuery(
                        "select o.id from Order o where o.paymentGroup.id = :groupId and o.skuId = :skuId",
                        Long.class)
                .setParameter("groupId", paymentGroupId(groupNumber))
                .setParameter("skuId", skuId)
                .getSingleResult();
    }

    void replaceStoredRequestId(String groupNumber, String replacementId) throws Exception {
        String previousId = latestRefundRequestId(groupNumber);
        var requestPayload =
                (ObjectNode)
                        mapper.readTree(
                                jdbc.queryForObject(
                                        "SELECT request_payload FROM core_refund_intent WHERE refund_request_id=?",
                                        String.class,
                                        previousId));
        requestPayload.put("refundRequestId", replacementId);
        tx.executeWithoutResult(
                t -> {
                    jdbc.update(
                            "UPDATE core_refund_intent SET refund_request_id=?,request_payload=? WHERE refund_request_id=?",
                            replacementId,
                            requestPayload.toString(),
                            previousId);
                    jdbc.update(
                            "UPDATE event_outbox SET payload=REPLACE(payload,?,?) WHERE topic='commerce.refund.requests.v1' AND message_key=?",
                            previousId,
                            replacementId,
                            groupNumber);
                });
    }
}
