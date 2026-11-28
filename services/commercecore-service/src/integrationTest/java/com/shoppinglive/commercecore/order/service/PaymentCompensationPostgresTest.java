package com.shoppinglive.commercecore.order.service;

import static com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.*;
import com.shoppinglive.commercecore.payment.dto.*;
import com.shoppinglive.commercecore.payment.relay.*;
import com.shoppinglive.commercecore.payment.repository.RefundIntentStore;
import com.shoppinglive.commercecore.payment.service.*;
import com.shoppinglive.common.core.BusinessException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.*;

class PaymentCompensationPostgresTest extends RefundResultPostgresSupport {
    @Autowired PaymentRelayDispatcher relayDispatcher;
    @Autowired PurchaseGuard guard;
    @Autowired RefundIntentStore intents;
    @MockitoSpyBean OrderTimeSource time;

    @Test
    @DisplayName("승인 응답 유실은 별도 보상을 기록하고 늦은 승인·만료·재전달로 주문을 성공시키지 않는다")
    void lostApprovalFencesLateSuccessAndExpiry() throws Exception {
        String groupNumber = prepareOrderForPayment(COUPON);
        var delivery = acceptApproval(groupNumber);
        relay.requestCompensationForUnknownApproval(delivery, Map.of("code", "UNKNOWN"));
        writeRefundRequestSample(groupNumber, "SystemRefundRequested");
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("COMPENSATION_PENDING");
        assertThat(intents.compensation(paymentGroupId(groupNumber)).status())
                .isEqualTo("REQUESTED");
        jdbc.update(
                "UPDATE payment_group SET processing_expires_at=CURRENT_TIMESTAMP-INTERVAL '1 second' WHERE id=?",
                paymentGroupId(groupNumber));
        assertThat(lifecycle.processPaymentDeadlineIfDue(paymentGroupId(groupNumber))).isFalse();
        relayDispatcher.dispatch(delivery);
        verifyNoInteractions(remote);
        relay.applyPaymentApproval(new Approved(PAYMENT_ID, groupNumber, 10000, Instant.now()));
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("COMPENSATION_PENDING");
        assertThat(available(501)).isEqualTo(17);
        assertThat(reserved(501)).isEqualTo(3);
        assertThat(couponStatus()).isEqualTo("RESERVED");
        String refundRequestId = latestRefundRequestId(groupNumber);
        var done = refundResultEvent(refundRequestId, "SUCCEEDED", 1, UUID.randomUUID().toString());
        applyRefundResult(done);
        applyRefundResult(done);
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("CANCELLED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(reserved(501)).isZero();
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
        assertThat(intents.compensation(paymentGroupId(groupNumber)).outcome())
                .isEqualTo("SUCCEEDED");
    }

    @Test
    @DisplayName("미승인 종료 결과는 금전 환불 없이 예약을 단일 해제하고 종료 주문은 유지한다")
    void noChargeAndAlreadyClosed() throws Exception {
        String groupNumber = prepareOrderForPayment(COUPON);
        var delivery = acceptApproval(groupNumber);
        relay.requestCompensationForUnknownApproval(delivery, Map.of("code", "UNKNOWN"));
        var done =
                refundResultEvent(
                        latestRefundRequestId(groupNumber),
                        "NO_CHARGE",
                        1,
                        UUID.randomUUID().toString());
        applyRefundResult(done);
        applyRefundResult(done);
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("CANCELLED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
        relay.applyPaymentApproval(new Approved(PAYMENT_ID, groupNumber, 10000, Instant.now()));
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("CANCELLED");
        assertThat(available(501)).isEqualTo(20);
    }

    @Test
    @DisplayName("만료 후 늦은 승인의 보상 완료는 종료 상태와 이미 반환한 자원을 유지한다")
    void expiredCompensationDoesNotRestockTwice() throws Exception {
        String groupNumber = prepareOrderForPayment(COUPON);
        jdbc.update(
                "UPDATE payment_group SET expires_at=CURRENT_TIMESTAMP-INTERVAL '1 second' WHERE id=?",
                paymentGroupId(groupNumber));
        lifecycle.processPaymentDeadlineIfDue(paymentGroupId(groupNumber));
        relay.applyPaymentApproval(new Approved(PAYMENT_ID, groupNumber, 10000, Instant.now()));
        applyRefundResult(
                refundResultEvent(
                        latestRefundRequestId(groupNumber),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString()));
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("EXPIRED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
    }

    @Test
    @DisplayName("승인과 보상 intent 경합은 같은 그룹 잠금으로 정상성공 또는 보상 중 하나에 수렴한다")
    void approvalCompensationRace() throws Exception {
        String groupNumber = prepareOrderForPayment();
        var delivery = acceptApproval(groupNumber);
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var approval =
                    pool.submit(
                            () -> {
                                gate.await();
                                relay.applyPaymentApproval(
                                        new Approved(
                                                PAYMENT_ID, groupNumber, 12000, Instant.now()));
                                return true;
                            });
            var unknownApproval =
                    pool.submit(
                            () -> {
                                gate.await();
                                relay.requestCompensationForUnknownApproval(
                                        delivery, Map.of("code", "UNKNOWN"));
                                return true;
                            });
            approval.get(20, TimeUnit.SECONDS);
            unknownApproval.get(20, TimeUnit.SECONDS);
        }
        if (intents.hasSystemCompensationIntent(paymentGroupId(groupNumber))) {
            assertThat(paymentGroupStatus(groupNumber)).isEqualTo("COMPENSATION_PENDING");
            assertThat(reserved(501)).isEqualTo(3);
        } else {
            assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAID");
            assertThat(reserved(501)).isZero();
        }
    }

    @Test
    @DisplayName("승인 HTTP 응답 유실은 처리기한까지 기다리고 기한 도달 뒤 보상·송신차단한다")
    void dispatcherRecordsTransportLossOnce() {
        String groupNumber = prepareOrderForPayment();
        var delivery = acceptApproval(groupNumber);
        when(remote.get(groupNumber))
                .thenReturn(
                        new Reply<>(
                                200,
                                true,
                                new Lookup(
                                        PAYMENT_ID, "CREATED", 12000, 0, groupNumber + "-1", null),
                                null,
                                null));
        when(remote.approve(eq(groupNumber), any()))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("승인 응답 유실"));
        relayDispatcher.dispatch(delivery);
        assertThat(intents.hasSystemCompensationIntent(paymentGroupId(groupNumber))).isFalse();
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAYMENT_CONFIRMING");
        jdbc.update(
                "UPDATE payment_group SET processing_expires_at=CURRENT_TIMESTAMP-INTERVAL '1 second' WHERE id=?",
                paymentGroupId(groupNumber));
        relayDispatcher.dispatch(delivery);
        verify(remote, times(1)).approve(eq(groupNumber), any());
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("COMPENSATION_PENDING");
        assertThat(intents.compensation(paymentGroupId(groupNumber)).status())
                .isEqualTo("REQUESTED");
        assertThat(reserved(501)).isEqualTo(3);
    }

    @Test
    @DisplayName("승인 요청이 HTTP 202를 반환하면 보상을 시작하지 않고 이후 승인 결과를 반영한다")
    void acceptedProcessingIsNotResponseLoss() {
        String groupNumber = prepareOrderForPayment();
        var delivery = acceptApproval(groupNumber);
        when(remote.get(groupNumber))
                .thenReturn(
                        new Reply<>(
                                200,
                                true,
                                new Lookup(
                                        PAYMENT_ID, "CREATED", 12000, 0, groupNumber + "-1", null),
                                null,
                                null));
        when(remote.approve(eq(groupNumber), any()))
                .thenReturn(
                        new Reply<>(
                                202,
                                true,
                                new ApprovalResult(PAYMENT_ID, "PENDING", null, null),
                                null,
                                null));
        relayDispatcher.dispatch(delivery);
        assertThat(intents.hasSystemCompensationIntent(paymentGroupId(groupNumber))).isFalse();
        relay.applyPaymentApproval(new Approved(PAYMENT_ID, groupNumber, 12000, Instant.now()));
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAID");
    }

    @Test
    @DisplayName("시스템 보상 실패·미확정은 주문 예약을 유지하고 사용자 취소 대기로 바꾸지 않는다")
    void systemFailedAndUnknownKeepReservations() throws Exception {
        String groupNumber = prepareOrderForPayment(COUPON);
        relay.requestCompensationForUnknownApproval(
                acceptApproval(groupNumber), Map.of("code", "UNKNOWN"));
        String refundRequestId = latestRefundRequestId(groupNumber),
                executionId = UUID.randomUUID().toString();
        applyRefundResult(refundResultEvent(refundRequestId, "UNKNOWN", 1, executionId));
        assertThat(intents.compensation(paymentGroupId(groupNumber)).status()).isEqualTo("UNKNOWN");
        applyRefundResult(refundResultEvent(refundRequestId, "FAILED", 2, executionId));
        assertThat(intents.compensation(paymentGroupId(groupNumber)).status()).isEqualTo("FAILED");
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("COMPENSATION_PENDING");
        assertThat(reserved(501)).isEqualTo(3);
        assertThat(couponStatus()).isEqualTo("RESERVED");
        assertThat(lifecycle.processPaymentDeadlineIfDue(paymentGroupId(groupNumber))).isFalse();
    }

    @Test
    @DisplayName("명시적 승인 HTTP 인증 거절은 응답 유실 보상을 생성하지 않는다")
    void rejectedHttpIsNotUnknownExecution() {
        String groupNumber = prepareOrderForPayment();
        var delivery = acceptApproval(groupNumber);
        when(remote.get(groupNumber))
                .thenReturn(
                        new Reply<>(
                                200,
                                true,
                                new Lookup(
                                        PAYMENT_ID, "CREATED", 12000, 0, groupNumber + "-1", null),
                                null,
                                null));
        when(remote.approve(eq(groupNumber), any()))
                .thenReturn(new Reply<>(401, false, null, "UNAUTHORIZED", null));
        relayDispatcher.dispatch(delivery);
        assertThat(intents.hasSystemCompensationIntent(paymentGroupId(groupNumber))).isFalse();
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAYMENT_CONFIRMING");
    }

    @Test
    @DisplayName("조회 중 보상이 먼저 커밋하면 승인 송신 시작 표시와 HTTP를 모두 차단한다")
    void compensationDuringLookupBlocksSendClaim() {
        String groupNumber = prepareOrderForPayment();
        var delivery = acceptApproval(groupNumber);
        when(remote.get(groupNumber))
                .thenAnswer(
                        call -> {
                            relay.requestCompensationForUnknownApproval(
                                    delivery, Map.of("code", "UNKNOWN"));
                            return new Reply<>(
                                    200,
                                    true,
                                    new Lookup(
                                            PAYMENT_ID,
                                            "CREATED",
                                            12000,
                                            0,
                                            groupNumber + "-1",
                                            null),
                                    null,
                                    null);
                        });
        relayDispatcher.dispatch(delivery);
        verify(remote, never()).approve(anyString(), any());
        assertThat(
                        jdbc.queryForObject(
                                "SELECT approval_send_started_at FROM order_payment_relay WHERE payment_group_id=?",
                                java.sql.Timestamp.class,
                                paymentGroupId(groupNumber)))
                .isNull();
        assertThat(intents.hasSystemCompensationIntent(paymentGroupId(groupNumber))).isTrue();
    }

    @Test
    @DisplayName("늦은 승인 뒤 시스템 환불 완료는 승인 사실을 보존하고 결제실패 알림을 발행하지 않는다")
    void systemCompletionDoesNotPublishRejectedPayment() throws Exception {
        String groupNumber = prepareOrderForPayment(COUPON);
        relay.requestCompensationForUnknownApproval(
                acceptApproval(groupNumber), Map.of("code", "UNKNOWN"));
        relay.applyPaymentApproval(new Approved(PAYMENT_ID, groupNumber, 10000, Instant.now()));
        var done =
                refundResultEvent(
                        latestRefundRequestId(groupNumber),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString());
        applyRefundResult(done);
        applyRefundResult(done);
        assertThat(relay.state(MEMBER_A, groupNumber).paymentStatus()).isEqualTo("APPROVED");
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("CANCELLED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM event_outbox WHERE event_type IN ('PaymentFailed','OrderFailed')",
                                Long.class))
                .isZero();
    }

    @Test
    @DisplayName("정상 결제 거절의 기존 알림은 REJECTED 사유로 한 번 유지한다")
    void normalDeclinePublishesOneRejectionNotification() throws Exception {
        String groupNumber = prepareOrderForPayment();
        var delivery = acceptApproval(groupNumber);
        relay.applyPaymentDecline(delivery, Map.of("status", "DECLINED"));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM event_outbox WHERE event_type='PaymentFailed'",
                                Long.class))
                .isEqualTo(1);
        assertThat(
                        mapper.readTree(
                                        jdbc.queryForObject(
                                                "SELECT payload FROM event_outbox WHERE event_type='PaymentFailed'",
                                                String.class))
                                .path("payload")
                                .path("failureCode")
                                .asText())
                .isEqualTo("REJECTED");
    }

    @Test
    @DisplayName("고객 환불 처리 중 시스템 보상 요청은 결제 완료 주문에서 무시되고 보상 의도를 만들지 않는다")
    void customerRefundInFlightIsNotCompensated() throws Exception {
        String groupNumber = createPaidOrder();
        refunds.request(MEMBER_A, groupNumber, "customer", selectQuantity(groupNumber, 1));
        tx.executeWithoutResult(
                t ->
                        refunds.compensateLocked(
                                groups.findById(paymentGroupId(groupNumber)).orElseThrow(),
                                "APPROVAL_UNKNOWN"));
        assertThat(intents.hasSystemCompensationIntent(paymentGroupId(groupNumber))).isFalse();
        assertThat(refundRequestEventCount(groupNumber)).isEqualTo(1);
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAID");
        assertThat(queries.refundableTargets(MEMBER_A, groupNumber).getFirst().heldQuantity())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("처리 시작 599초에는 예약을 유지하고 600초에 결제 그룹과 주문을 보상 대기로 전환한다")
    void processingDeadlineHasExactBoundaryAndDoesNotExtend() throws Exception {
        String groupNumber = prepareOrderForPayment(COUPON);
        var delivery = acceptApproval(groupNumber);
        Instant deadline =
                groups.findById(paymentGroupId(groupNumber)).orElseThrow().getProcessingExpiresAt();
        doReturn(deadline.minusSeconds(1)).when(time).now();
        assertThat(lifecycle.processPaymentDeadlineIfDue(paymentGroupId(groupNumber))).isFalse();
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAYMENT_CONFIRMING");
        assertThat(refundRequestEventCount(groupNumber)).isZero();
        assertThat(acceptApproval(groupNumber).requestId()).isEqualTo(delivery.requestId());
        relay.recordDeliveryForRetry(delivery, Map.of("code", "TRANSPORT_UNKNOWN"), null);
        assertThat(
                        groups.findById(paymentGroupId(groupNumber))
                                .orElseThrow()
                                .getProcessingExpiresAt())
                .isEqualTo(deadline);
        doReturn(deadline).when(time).now();
        assertThat(lifecycle.processPaymentDeadlineIfDue(paymentGroupId(groupNumber))).isTrue();
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("COMPENSATION_PENDING");
        assertThat(
                        jdbc.queryForList(
                                "SELECT status FROM orders WHERE payment_group_id=?",
                                String.class,
                                paymentGroupId(groupNumber)))
                .containsOnly("COMPENSATION_PENDING");
        assertThat(refundRequestEventCount(groupNumber)).isEqualTo(1);
        String refundRequestId = latestRefundRequestId(groupNumber);
        assertThat(lifecycle.processPaymentDeadlineIfDue(paymentGroupId(groupNumber))).isFalse();
        relay.requestCompensationForUnknownApproval(delivery, Map.of("code", "UNKNOWN"));
        assertThat(latestRefundRequestId(groupNumber)).isEqualTo(refundRequestId);
        assertThat(refundRequestEventCount(groupNumber)).isEqualTo(1);
        var outgoing =
                mapper.readTree(
                        jdbc.queryForObject(
                                "SELECT request_payload FROM core_refund_intent WHERE refund_request_id=?",
                                String.class,
                                refundRequestId));
        assertThat(outgoing.path("purpose").asText()).isEqualTo("SYSTEM_COMPENSATION");
        assertThat(outgoing.path("orderRef").asText()).isEqualTo(groupNumber);
        assertThat(available(501)).isEqualTo(17);
        assertThat(reserved(501)).isEqualTo(3);
        assertThat(couponStatus()).isEqualTo("RESERVED");
        assertThat(relay.loadViewAfterDeadlineCheck(MEMBER_A, groupNumber).order().status())
                .isEqualTo("COMPENSATION_PENDING");
        assertThat(relay.loadViewAfterDeadlineCheck(MEMBER_A, groupNumber).order().items())
                .allSatisfy(item -> assertThat(item.status()).isEqualTo("COMPENSATION_PENDING"));
        assertThat(relay.findActiveAfterDeadlineCheck(MEMBER_A)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("결제 조회나 승인 응답이 UNKNOWN이면 처리 기한 전에도 보상 대기로 전환한다")
    void explicitUnknownImmediatelyCompensates(boolean lookupUnknown) {
        String groupNumber = prepareOrderForPayment(COUPON);
        var delivery = acceptApproval(groupNumber);
        String lookupStatus;
        if (lookupUnknown) {
            lookupStatus = "UNKNOWN";
        } else {
            lookupStatus = "CREATED";
        }
        when(remote.get(groupNumber))
                .thenReturn(
                        new Reply<>(
                                200,
                                true,
                                new Lookup(
                                        PAYMENT_ID,
                                        lookupStatus,
                                        10000,
                                        0,
                                        groupNumber + "-1",
                                        null),
                                null,
                                null));
        if (!lookupUnknown)
            when(remote.approve(eq(groupNumber), any()))
                    .thenReturn(
                            new Reply<>(
                                    202,
                                    true,
                                    new ApprovalResult(PAYMENT_ID, "UNKNOWN", null, null),
                                    null,
                                    null));
        relayDispatcher.dispatch(delivery);
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("COMPENSATION_PENDING");
        assertThat(refundRequestEventCount(groupNumber)).isEqualTo(1);
        assertThat(reserved(501)).isEqualTo(3);
        relayDispatcher.dispatch(delivery);
        verify(remote, times(1)).get(groupNumber);
        int expectedApprovalCalls;
        if (lookupUnknown) {
            expectedApprovalCalls = 0;
        } else {
            expectedApprovalCalls = 1;
        }
        verify(remote, times(expectedApprovalCalls)).approve(eq(groupNumber), any());
    }

    @Test
    @DisplayName("상태전이 뒤 Outbox 장애는 그룹·항목·의도·원문을 전부 롤백하고 같은 경계 재시도로 복구한다")
    void compensationOutboxFailureRollsBackStateAndIntent() {
        String groupNumber = prepareOrderForPayment(COUPON);
        acceptApproval(groupNumber);
        doReturn(
                        groups.findById(paymentGroupId(groupNumber))
                                .orElseThrow()
                                .getProcessingExpiresAt())
                .when(time)
                .now();
        tx.executeWithoutResult(
                t ->
                        doThrow(new IllegalStateException("보상 Outbox 장애"))
                                .when(outbox)
                                .append(eq("commerce.refund.requests.v1"), any()));
        try {
            assertThatThrownBy(
                            () ->
                                    lifecycle.processPaymentDeadlineIfDue(
                                            paymentGroupId(groupNumber)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAYMENT_CONFIRMING");
            assertThat(
                            jdbc.queryForList(
                                    "SELECT status FROM orders WHERE payment_group_id=?",
                                    String.class,
                                    paymentGroupId(groupNumber)))
                    .containsOnly("PAYMENT_CONFIRMING");
            assertThat(intents.hasSystemCompensationIntent(paymentGroupId(groupNumber))).isFalse();
            assertThat(refundRequestEventCount(groupNumber)).isZero();
            assertThat(reserved(501)).isEqualTo(3);
            assertThat(couponStatus()).isEqualTo("RESERVED");
        } finally {
            tx.executeWithoutResult(
                    t -> doCallRealMethod().when(outbox).append(anyString(), any()));
        }
        assertThat(lifecycle.processPaymentDeadlineIfDue(paymentGroupId(groupNumber))).isTrue();
        assertThat(refundRequestEventCount(groupNumber)).isEqualTo(1);
    }

    @Test
    @DisplayName("기한 만료와 UNKNOWN 응답이 겹치면 보상 요청은 한 건만 생성하고 예약을 유지한다")
    void concurrentDeadlineAndUnknownCreateOneIntent() throws Exception {
        String groupNumber = prepareOrderForPayment(COUPON);
        var delivery = acceptApproval(groupNumber);
        doReturn(
                        groups.findById(paymentGroupId(groupNumber))
                                .orElseThrow()
                                .getProcessingExpiresAt())
                .when(time)
                .now();
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var expiry =
                    pool.submit(
                            () -> {
                                gate.await();
                                return lifecycle.processPaymentDeadlineIfDue(
                                        paymentGroupId(groupNumber));
                            });
            var unknownApproval =
                    pool.submit(
                            () -> {
                                gate.await();
                                relay.requestCompensationForUnknownApproval(
                                        delivery, Map.of("code", "UNKNOWN"));
                                return true;
                            });
            expiry.get(20, TimeUnit.SECONDS);
            unknownApproval.get(20, TimeUnit.SECONDS);
        }
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("COMPENSATION_PENDING");
        assertThat(refundRequestEventCount(groupNumber)).isEqualTo(1);
        assertThat(reserved(501)).isEqualTo(3);
        assertThat(couponStatus()).isEqualTo("RESERVED");
    }

    @Test
    @DisplayName("보상 대기 중에는 승인·결제창·만료·취소로 상태를 바꿀 수 없고 뒤늦은 승인은 기록만 남긴다")
    void compensationPendingCannotBeBypassed() {
        String groupNumber = prepareOrderForPayment(COUPON);
        var delivery = acceptApproval(groupNumber);
        relay.requestCompensationForUnknownApproval(delivery, Map.of("code", "UNKNOWN"));
        assertThatThrownBy(() -> acceptApproval(groupNumber)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> lifecycle.cancel(MEMBER_A, groupNumber))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> relayDispatcher.checkout(MEMBER_A, groupNumber))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                refunds.request(
                                        MEMBER_A,
                                        groupNumber,
                                        "no-user-refund",
                                        selectAllRemaining()))
                .isInstanceOf(BusinessException.class);
        assertThat(lifecycle.processPaymentDeadlineIfDue(paymentGroupId(groupNumber))).isFalse();
        assertThat(relay.claimApprovalSend(delivery)).isFalse();
        relayDispatcher.dispatch(delivery);
        verifyNoInteractions(remote);
        relay.applyPaymentApproval(new Approved(PAYMENT_ID, groupNumber, 10000, Instant.now()));
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("COMPENSATION_PENDING");
        assertThat(reserved(501)).isEqualTo(3);
    }

    @Test
    @DisplayName("보상 대기 주문이 있어도 같은 회원은 새 주문을 만들 수 있고 결제 대기 주문은 1건만 허용한다")
    void compensationPendingAllowsNewPurchaseWithOneActive() throws Exception {
        String old = prepareOrderForPayment(COUPON);
        relay.requestCompensationForUnknownApproval(acceptApproval(old), Map.of("code", "UNKNOWN"));
        assertThat(paymentGroupStatus(old)).isEqualTo("COMPENSATION_PENDING");
        assertThat(couponStatus()).isEqualTo("RESERVED");
        String fresh = prepareOrderForPayment(null, PAYMENT_ID + 1);
        assertThat(paymentGroupStatus(fresh)).isEqualTo("PENDING_PAYMENT");
        assertThat(couponStatus()).isEqualTo("RESERVED");
        assertThat(reserved(501)).isEqualTo(6);
        assertThat(relay.findActiveAfterDeadlineCheck(MEMBER_A).orElseThrow().order().orderNumber())
                .isEqualTo(fresh);
        assertThatThrownBy(() -> prepareOrderForPayment()).isInstanceOf(BusinessException.class);
        assertThat(paymentGroupStatus(old)).isEqualTo("COMPENSATION_PENDING");
        assertThat(reserved(501)).isEqualTo(6);
        assertThat(paymentGroupStatus(fresh)).isEqualTo("PENDING_PAYMENT");
    }

    @Test
    @DisplayName("원결제 ID가 없으면 paymentId 필수 계약에 맞지 않아 보상 요청을 만들지 않고 상태를 바꾸지 않는다")
    void compensationWithoutPaymentIdIsRefused() throws Exception {
        String groupNumber = prepareOrderForPayment();
        jdbc.update(
                "UPDATE order_payment_relay SET remote_payment_id=NULL WHERE payment_group_id=?",
                paymentGroupId(groupNumber));
        jdbc.update(
                "UPDATE payment_group SET payment_id=NULL,status='PAYMENT_CONFIRMING',processing_expires_at=CURRENT_TIMESTAMP+INTERVAL '10 minutes' WHERE id=?",
                paymentGroupId(groupNumber));
        jdbc.update(
                "UPDATE orders SET status='PAYMENT_CONFIRMING' WHERE payment_group_id=?",
                paymentGroupId(groupNumber));
        assertThatThrownBy(
                        () ->
                                tx.executeWithoutResult(
                                        t -> {
                                            guard.lock(MEMBER_A);
                                            refunds.compensateLocked(
                                                    groups.lockById(paymentGroupId(groupNumber))
                                                            .orElseThrow(),
                                                    "APPROVAL_UNKNOWN");
                                        }))
                .isInstanceOf(BusinessException.class);
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAYMENT_CONFIRMING");
        assertThat(reserved(501)).isEqualTo(3);
        assertThat(refundRequestEventCount(groupNumber)).isZero();
        verifyNoInteractions(remote);
    }

    @Test
    @DisplayName("동시에 같은 완료 결과를 받아도 취소·재고·쿠폰은 한 번만 확정한다")
    void concurrentCompensationCompletionReleasesOnce() throws Exception {
        String groupNumber = prepareOrderForPayment(COUPON);
        relay.requestCompensationForUnknownApproval(
                acceptApproval(groupNumber), Map.of("code", "UNKNOWN"));
        var done =
                refundResultEvent(
                        latestRefundRequestId(groupNumber),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString());
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var firstDelivery =
                    pool.submit(
                            () -> {
                                gate.await();
                                return applyRefundResult(done);
                            });
            var secondDelivery =
                    pool.submit(
                            () -> {
                                gate.await();
                                return applyRefundResult(done);
                            });
            assertThat(
                            List.of(
                                    firstDelivery.get(20, TimeUnit.SECONDS),
                                    secondDelivery.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("CANCELLED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(reserved(501)).isZero();
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM core_refund_result_event", Long.class))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("승인 요청에서 HTTP 500을 받으면 기존 처리 기한까지 보상을 보류한다")
    void ambiguousHttpFailureDoesNotImmediatelyCompensate() {
        String groupNumber = prepareOrderForPayment();
        var delivery = acceptApproval(groupNumber);
        when(remote.get(groupNumber))
                .thenReturn(
                        new Reply<>(
                                200,
                                true,
                                new Lookup(
                                        PAYMENT_ID, "CREATED", 12000, 0, groupNumber + "-1", null),
                                null,
                                null));
        when(remote.approve(eq(groupNumber), any()))
                .thenReturn(new Reply<>(500, false, null, "INTERNAL", null));
        relayDispatcher.dispatch(delivery);
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("PAYMENT_CONFIRMING");
        assertThat(intents.hasSystemCompensationIntent(paymentGroupId(groupNumber))).isFalse();
        assertThat(refundRequestEventCount(groupNumber)).isZero();
    }

    @Test
    @DisplayName("보상 완료 저장에 실패하면 주문 취소와 예약 해제를 롤백하고 같은 결과를 다시 적용할 수 있다")
    void systemCompletionDatabaseFailureRollsBackResources() throws Exception {
        String groupNumber = prepareOrderForPayment(COUPON);
        relay.requestCompensationForUnknownApproval(
                acceptApproval(groupNumber), Map.of("code", "UNKNOWN"));
        var done =
                refundResultEvent(
                        latestRefundRequestId(groupNumber),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString());
        jdbc.execute(
                "CREATE FUNCTION reject_compensation_completion() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION '완료저장 장애'; END $$");
        jdbc.execute(
                "CREATE TRIGGER reject_compensation_completion BEFORE UPDATE ON core_refund_intent FOR EACH ROW EXECUTE FUNCTION reject_compensation_completion()");
        try {
            assertThatThrownBy(() -> applyRefundResult(done)).isInstanceOf(RuntimeException.class);
            assertThat(paymentGroupStatus(groupNumber)).isEqualTo("COMPENSATION_PENDING");
            assertThat(
                            jdbc.queryForList(
                                    "SELECT status FROM orders WHERE payment_group_id=?",
                                    String.class,
                                    paymentGroupId(groupNumber)))
                    .containsOnly("COMPENSATION_PENDING");
            assertThat(available(501)).isEqualTo(17);
            assertThat(reserved(501)).isEqualTo(3);
            assertThat(couponStatus()).isEqualTo("RESERVED");
            assertThat(intents.compensation(paymentGroupId(groupNumber)).status())
                    .isEqualTo("REQUESTED");
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT COUNT(*) FROM core_refund_result_event", Long.class))
                    .isZero();
        } finally {
            jdbc.execute("DROP TRIGGER reject_compensation_completion ON core_refund_intent");
            jdbc.execute("DROP FUNCTION reject_compensation_completion()");
        }
        assertThat(applyRefundResult(done)).isTrue();
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("CANCELLED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(reserved(501)).isZero();
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUCCEEDED", "NO_CHARGE"})
    @DisplayName("보상 실패 후 같은 실행의 상위 버전 완료 결과가 오면 주문을 취소하고 예약을 한 번 해제한다")
    void failedSystemResultCanConvergeWithoutNewRequest(String finalStatus) throws Exception {
        String groupNumber = prepareOrderForPayment(COUPON);
        relay.requestCompensationForUnknownApproval(
                acceptApproval(groupNumber), Map.of("code", "UNKNOWN"));
        String refundRequestId = latestRefundRequestId(groupNumber),
                executionId = UUID.randomUUID().toString();
        var unknown = refundResultEvent(refundRequestId, "UNKNOWN", 1, executionId);
        var failed = refundResultEvent(refundRequestId, "FAILED", 2, executionId);
        applyRefundResult(unknown);
        applyRefundResult(failed);
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("COMPENSATION_PENDING");
        assertThat(reserved(501)).isEqualTo(3);
        assertThat(intents.compensation(paymentGroupId(groupNumber)).completedAt()).isNull();
        var done = refundResultEvent(refundRequestId, finalStatus, 3, executionId);
        applyRefundResult(done);
        assertThat(applyRefundResult(done)).isFalse();
        assertThat(applyRefundResult(failed)).isFalse();
        assertThat(applyRefundResult(unknown)).isFalse();
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("CANCELLED");
        assertThat(
                        jdbc.queryForList(
                                "SELECT status FROM orders WHERE payment_group_id=?",
                                String.class,
                                paymentGroupId(groupNumber)))
                .containsOnly("CANCELLED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(reserved(501)).isZero();
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
        assertThat(latestRefundRequestId(groupNumber)).isEqualTo(refundRequestId);
        assertThat(refundRequestEventCount(groupNumber)).isEqualTo(1);
        assertThat(intents.compensation(paymentGroupId(groupNumber)).status())
                .isEqualTo("COMPLETED");
        assertThatThrownBy(
                        () ->
                                applyRefundResult(
                                        refundResultEvent(
                                                refundRequestId, "FAILED", 4, executionId)))
                .isInstanceOf(BusinessException.class);
    }

    private long refundRequestEventCount(String groupNumber) {
        return entities.createQuery(
                        """
                select count(m) from OutboxMessage m
                where m.topic = 'commerce.refund.requests.v1' and m.eventType = 'RefundRequested'
                  and m.messageKey = :groupNumber
                """,
                        Long.class)
                .setParameter("groupNumber", groupNumber)
                .getSingleResult();
    }
}
