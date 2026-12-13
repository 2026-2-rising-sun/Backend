package com.shoppinglive.commercecore.order.service;

import static com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.order.dto.CreateOrderSheetRequest;
import com.shoppinglive.commercecore.payment.relay.*;
import com.shoppinglive.common.outbox.EventOutbox;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.ResourceAccessException;

@SpringBootTest(
        properties = {
            "commerce.commission-rate=0.1250",
            "commercecore.product.lookup.mode=local",
            "commercecore.payment-relay.recovery-enabled=false"
        })
@AutoConfigureMockMvc
class PaymentRelayPostgresTest extends OrderSheetPostgresSupport {
    static final String SELLER_B = "44444444-4444-4444-8444-444444444444";
    @Autowired PaymentRelayService relay;
    @Autowired PaymentRelayDispatcher relayDispatcher;
    @Autowired PaymentRelayStore relayStore;
    @Autowired ObjectMapper mapper;
    @MockitoBean PaymentRelayClient remote;
    @MockitoSpyBean OrderTimeSource time;
    @MockitoSpyBean EventOutbox outbox;
    @MockitoSpyBean OrderSheetService transactionalSheets;
    @Autowired PaymentGroupDeadlineScheduler expiryScheduler;
    Create remoteCreate;
    String remoteStatus;
    String remotePgOrderId;
    Instant approvedAt;
    final long paymentId = 7001;

    @BeforeEach
    void partnerContractDouble() {
        remoteCreate = null;
        remoteStatus = "CREATED";
        remotePgOrderId = null;
        approvedAt = null;
        jdbc.update("UPDATE product SET seller_id=? WHERE id=102", SELLER_B);
        when(remote.create(any()))
                .thenAnswer(
                        i -> {
                            Create body = i.getArgument(0);
                            if (remoteCreate == null) {
                                remoteCreate = body;
                                remotePgOrderId = body.orderRef() + "-1";
                            } else assertThat(body).isEqualTo(remoteCreate);
                            return new Reply<>(
                                    201,
                                    true,
                                    new Created(
                                            paymentId,
                                            remoteStatus,
                                            body.orderRef() + "-1",
                                            "TOSS",
                                            body.amount(),
                                            body.expiresAt()),
                                    null,
                                    null);
                        });
        when(remote.get(anyString()))
                .thenAnswer(
                        i ->
                                new Reply<>(
                                        200,
                                        true,
                                        new Lookup(
                                                paymentId,
                                                remoteStatus,
                                                remoteCreate.amount(),
                                                0,
                                                remotePgOrderId,
                                                "TOSS",
                                                approvedAt),
                                        null,
                                        null));
        doAnswer(
                        i -> {
                            remoteStatus = "APPROVING";
                            return new Reply<>(
                                    202,
                                    true,
                                    new ApprovalResult(paymentId, "PENDING", null, null),
                                    null,
                                    "/v1/internal/payments/" + remoteCreate.orderRef());
                        })
                .when(remote)
                .approve(anyString(), any());
    }

    PaymentRelayService.Creation createRelay(String key, boolean coupon) {
        long expectedAmount = 11000L;
        String couponId = null;
        Long couponSkuId = null;
        if (coupon) {
            expectedAmount = 9000L;
            couponId = COUPON;
            couponSkuId = 501L;
        }
        return relay.create(
                MEMBER_A,
                key,
                new RelayOrderRequest(
                        List.of(
                                new CreateOrderSheetRequest.Item(501L, 2),
                                new CreateOrderSheetRequest.Item(502L, 1)),
                        null,
                        "구매자",
                        "01012345678",
                        expectedAmount,
                        couponId,
                        couponSkuId));
    }

    void dispatchPaymentPreparation(String number) {
        relayDispatcher.dispatch(relay.prepare(MEMBER_A, number));
    }

    Approval approvalRequest() {
        return new Approval(MEMBER_A, "toss-key", remotePgOrderId, remoteCreate.amount());
    }

    PaymentDeliveryStore.Delivery acceptApproval(String number) {
        return relay.acceptApproval(MEMBER_A, number, "approval", approvalRequest());
    }

    void advanceClockToProcessingDeadline(String number) {
        doReturn(groups.findById(paymentGroupId(number)).orElseThrow().getProcessingExpiresAt())
                .when(time)
                .now();
    }

    Approved approvedPayment(String number) {
        return new Approved(paymentId, number, remoteCreate.amount(), Instant.now());
    }

    long insertCartItem(String member, long sku, int quantity) {
        return jdbc.queryForObject(
                "INSERT INTO cart_item(member_id,product_id,sku_id,quantity,version,created_at,updated_at) SELECT ?,product_id,id,?,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP FROM sku WHERE id=? RETURNING id",
                Long.class,
                member,
                quantity,
                sku);
    }

    String createOrderFromCartItem(long cart) {
        return relay.create(
                        MEMBER_A,
                        "cart-cleanup",
                        new RelayOrderRequest(
                                null,
                                List.of(
                                        new com.shoppinglive.commercecore.cart.dto.CartSelection(
                                                cart, 0L)),
                                "구매자",
                                "01012345678",
                                6000L,
                                COUPON,
                                501L))
                .number();
    }

    boolean cartExists(long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM cart_item WHERE id=?", Integer.class, id)
                == 1;
    }

    @ParameterizedTest
    @ValueSource(strings = {"unchanged", "quantity", "readded"})
    @DisplayName("최초 승인은 구매 SKU의 변경·재추가 행을 정리하고 다른 SKU·회원과 성공 후 재담기를 보존한다")
    void cleansPurchasedSkuOnce(String edit) {
        long selected = insertCartItem(MEMBER_A, 501, 2);
        long otherSku = insertCartItem(MEMBER_A, 503, 3);
        long otherProduct = insertCartItem(MEMBER_A, 502, 1);
        long otherMember = insertCartItem(MEMBER_B, 501, 4);
        String number = createOrderFromCartItem(selected);
        dispatchPaymentPreparation(number);
        acceptApproval(number);
        long current = selected;
        if (edit.equals("quantity"))
            jdbc.update("UPDATE cart_item SET quantity=7,version=version+1 WHERE id=?", selected);
        if (edit.equals("readded")) {
            jdbc.update("DELETE FROM cart_item WHERE id=?", selected);
            current = insertCartItem(MEMBER_A, 501, 8);
        }
        var approved = approvedPayment(number);
        assertThat(relay.applyPaymentApproval(approved)).isTrue();
        assertThat(cartExists(current)).isFalse();
        assertThat(cartExists(otherSku)).isTrue();
        assertThat(cartExists(otherProduct)).isTrue();
        assertThat(cartExists(otherMember)).isTrue();
        assertThat(
                        jdbc.queryForMap(
                                "SELECT source_cart_item_id,source_cart_item_version FROM orders WHERE payment_group_id=?",
                                paymentGroupId(number)))
                .containsEntry("source_cart_item_id", selected)
                .containsEntry("source_cart_item_version", 0L);
        long readded = insertCartItem(MEMBER_A, 501, 5);
        assertThat(relay.applyPaymentApproval(approved)).isFalse();
        assertThat(cartExists(readded)).isTrue();
        assertThat(reserved(501)).isZero();
        assertThat(available(501)).isEqualTo(18);
        assertThat(couponStatus()).isEqualTo("USED");
    }

    @Test
    @DisplayName("직접 구매 성공은 같은 회원의 동일 SKU 장바구니를 보존한다")
    void directPurchaseKeepsCart() {
        long cart = insertCartItem(MEMBER_A, 501, 2);
        String number = createRelay("direct", false).number();
        dispatchPaymentPreparation(number);
        acceptApproval(number);
        assertThat(relay.applyPaymentApproval(approvedPayment(number))).isTrue();
        assertThat(cartExists(cart)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"declined", "cancelled", "expired", "late"})
    @DisplayName("결제 실패·취소·만료와 만료 후 늦은 승인은 장바구니를 정리하지 않는다")
    void unsuccessfulOrdersKeepCart(String outcome) {
        long cart = insertCartItem(MEMBER_A, 501, 2);
        String number = createOrderFromCartItem(cart);
        if (outcome.equals("cancelled")) lifecycle.cancel(MEMBER_A, number);
        else if (outcome.equals("expired")) {
            movePaymentDeadlineToPast(sheets.loadAfterDeadlineCheck(MEMBER_A, number));
            assertThat(lifecycle.processPaymentDeadlineIfDue(paymentGroupId(number))).isTrue();
        } else {
            dispatchPaymentPreparation(number);
            var delivery = acceptApproval(number);
            if (outcome.equals("declined")) {
                relay.applyPaymentDecline(delivery, Map.of("status", "DECLINED"));
                lifecycle.cancel(MEMBER_A, number);
            } else {
                advanceClockToProcessingDeadline(number);
                assertThat(relay.applyPaymentApproval(approvedPayment(number))).isTrue();
            }
        }
        assertThat(cartExists(cart)).isTrue();
        if (outcome.equals("late"))
            assertThat(relay.state(MEMBER_A, number).orderStatus())
                    .isEqualTo("COMPENSATION_PENDING");
        assertThat(reserved(501)).isZero();
        assertThat(available(501)).isEqualTo(20);
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
    }

    @Test
    @DisplayName("성공 알림 저장 실패는 Cart 삭제·주문·재고·쿠폰·승인 멱등표식을 롤백하고 재시도한다")
    void rollsBackCartCleanupAndRetriesApproval() {
        long cart = insertCartItem(MEMBER_A, 501, 2);
        String number = createOrderFromCartItem(cart);
        dispatchPaymentPreparation(number);
        acceptApproval(number);
        EventOutbox target =
                org.springframework.test.util.AopTestUtils.getUltimateTargetObject(outbox);
        doThrow(new IllegalStateException("성공 알림 저장 실패"))
                .when(target)
                .append(
                        eq(
                                com.shoppinglive.commercecore.order.event.PaymentGroupEventPublisher
                                        .TOPIC),
                        any());
        var approved = approvedPayment(number);
        assertThatThrownBy(() -> relay.applyPaymentApproval(approved))
                .isInstanceOf(IllegalStateException.class);
        assertThat(cartExists(cart)).isTrue();
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PROCESSING");
        assertThat(
                        jdbc.queryForList(
                                "SELECT status FROM orders WHERE payment_group_id=?",
                                String.class,
                                paymentGroupId(number)))
                .containsOnly("PAYMENT_CONFIRMING");
        assertThat(reserved(501)).isEqualTo(2);
        assertThat(couponStatus()).isEqualTo("RESERVED");
        assertThat(relayStore.binding(paymentGroupId(number)).approvedAt()).isNull();
        doCallRealMethod()
                .when(target)
                .append(
                        eq(
                                com.shoppinglive.commercecore.order.event.PaymentGroupEventPublisher
                                        .TOPIC),
                        any());
        assertThat(relay.applyPaymentApproval(approved)).isTrue();
        assertThat(cartExists(cart)).isFalse();
        assertThat(reserved(501)).isZero();
        assertThat(couponStatus()).isEqualTo("USED");
    }

    @Test
    @DisplayName("결제를 준비하면 판매자별 할인 후 금액과 수수료율이 보존되고 주문은 원래 기한까지 PENDING으로 유지된다")
    void preparationPreservesPendingAndImmutableSellerSnapshot() throws Exception {
        var created = createRelay("snapshot", true);
        String number = created.number();
        var before = relay.state(MEMBER_A, number);
        verifyNoInteractions(remote);
        dispatchPaymentPreparation(number);
        var after = relay.state(MEMBER_A, number);
        assertThat(after.orderStatus()).isEqualTo("PENDING");
        assertThat(after.processingExpiresAt()).isNull();
        assertThat(after.expiresAt()).isEqualTo(before.expiresAt());
        assertThat(after.paymentId()).isEqualTo(paymentId);
        assertThat(remoteCreate.sellerAmounts())
                .extracting(SellerAmount::sellerOrderNumber)
                .containsExactly(number + "-S1", number + "-S2");
        assertThat(remoteCreate.sellerAmounts())
                .extracting(SellerAmount::amount)
                .containsExactly(6000L, 3000L);
        assertThat(remoteCreate.sellerAmounts())
                .allSatisfy(s -> assertThat(s.commissionRate()).isEqualByComparingTo("0.1250"));
        jdbc.update("UPDATE sku SET price=99999 WHERE id=501");
        assertThat(createRelay("snapshot", true).number()).isEqualTo(number);
        var storedGroup = groups.findById(paymentGroupId(number)).orElseThrow();
        assertThat(remoteCreate.orderRef()).isEqualTo(storedGroup.getGroupNumber());
        assertThat(remoteCreate.buyerId()).isEqualTo(storedGroup.getMemberId());
        assertThat(remoteCreate.amount()).isEqualTo(storedGroup.getPayableAmount());
        assertThat(remoteCreate.expiresAt()).isEqualTo(storedGroup.getExpiresAt());
        assertThat(relayStore.loadSellerAmounts(storedGroup.getId()))
                .containsExactlyElementsOf(remoteCreate.sellerAmounts());
        assertThat(couponStatus()).isEqualTo("RESERVED");
        assertThat(reserved(501)).isEqualTo(2);
        var createdPayload =
                mapper.readTree(
                        jdbc.queryForObject(
                                "SELECT payload FROM event_outbox WHERE event_type='PaymentGroupCreated'",
                                String.class));
        assertThat(createdPayload.path("payload").path("orders").findValuesAsText("amount"))
                .containsExactly("6000", "3000");
    }

    @Test
    @DisplayName("승인 접수만 별도600초와 HTTP 전달 원문을 함께 저장하며 재요청으로 연장하지 않는다")
    void approvalAcceptanceCommitsBeforeHttpAndDoesNotExtend() {
        String number = createRelay("accept", false).number();
        dispatchPaymentPreparation(number);
        clearInvocations(remote);
        var originalExpiry = relay.state(MEMBER_A, number).expiresAt();
        var accepted = acceptApproval(number);
        var state = relay.state(MEMBER_A, number);
        verifyNoInteractions(remote);
        assertThat(state.orderStatus()).isEqualTo("PROCESSING");
        assertThat(state.processingExpiresAt()).isAfter(originalExpiry.minusSeconds(1));
        doReturn(state.processingExpiresAt().minusSeconds(1)).when(time).now();
        assertThat(acceptApproval(number).requestId()).isEqualTo(accepted.requestId());
        assertThat(relay.state(MEMBER_A, number).processingExpiresAt())
                .isEqualTo(state.processingExpiresAt());
        assertThatThrownBy(() -> relay.acceptApproval(MEMBER_A, number, "other", approvalRequest()))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
        var changed =
                new Approval(MEMBER_A, "other-payment-key", remotePgOrderId, remoteCreate.amount());
        assertThatThrownBy(() -> relay.acceptApproval(MEMBER_A, number, "approval", changed))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class)
                .hasMessage("기존 중계 요청과 입력이 다릅니다.");
        assertThat(deliveries.findDelivery(paymentGroupId(number), "APPROVAL").requestId())
                .isEqualTo(accepted.requestId());
    }

    @Test
    @DisplayName("승인202와 UNKNOWN 조회는 처리 기한 전 주문·예약을 유지하고 보상을 만들지 않는다")
    void keepsReservationsForUnknownApprovalUntilDeadline() {
        String number = createRelay("unknown", true).number();
        dispatchPaymentPreparation(number);
        var delivery = acceptApproval(number);
        relayDispatcher.dispatch(delivery);
        remoteStatus = "UNKNOWN";
        relayDispatcher.dispatch(deliveries.get(delivery.requestId()));
        relayDispatcher.dispatch(deliveries.get(delivery.requestId()));
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PROCESSING");
        assertThat(relay.state(MEMBER_A, number).paymentStatus()).isEqualTo("UNKNOWN");
        assertThat(relay.state(MEMBER_A, number).compensation()).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM core_refund_intent", Long.class))
                .isZero();
        assertThat(reserved(501)).isEqualTo(2);
        assertThat(couponStatus()).isEqualTo("RESERVED");
        verify(remote, times(1)).approve(anyString(), any());
        assertThat(deliveries.get(delivery.requestId()).status()).isEqualTo("UNKNOWN");
    }

    @Test
    @DisplayName("승인 응답 유실 뒤600초 전 정상 승인 사실은 보상 없이 PAID로 복구한다")
    void lostApprovalResponseRecoversByLookup() {
        String number = createRelay("lost", true).number();
        dispatchPaymentPreparation(number);
        doAnswer(
                        i -> {
                            remoteStatus = "APPROVED";
                            approvedAt = Instant.now();
                            throw new ResourceAccessException("승인 응답 유실");
                        })
                .when(remote)
                .approve(anyString(), any());
        var delivery = acceptApproval(number);
        relayDispatcher.dispatch(delivery);
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PROCESSING");
        relayDispatcher.dispatch(deliveries.findDelivery(paymentGroupId(number), "APPROVAL"));
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PAID");
        assertThat(relay.state(MEMBER_A, number).compensation()).isNull();
        assertThat(available(501)).isEqualTo(18);
        assertThat(reserved(501)).isZero();
        assertThat(couponStatus()).isEqualTo("USED");
        verify(remote, times(1)).approve(anyString(), any());
        assertThat(
                        relay.applyPaymentApproval(
                                new Approved(paymentId, number, remoteCreate.amount(), approvedAt)))
                .isFalse();
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PAID");
    }

    @Test
    @DisplayName("HTTP 전 프로세스 종료에 해당하는 저장 원문은 새 전달기로 복구한다")
    void newDispatcherRecoversCommittedApproval() {
        String number = createRelay("restart", false).number();
        dispatchPaymentPreparation(number);
        acceptApproval(number);
        doAnswer(
                        i -> {
                            remoteStatus = "APPROVED";
                            approvedAt = Instant.now();
                            return new Reply<>(
                                    200,
                                    true,
                                    new ApprovalResult(paymentId, "APPROVED", null, null),
                                    null,
                                    null);
                        })
                .when(remote)
                .approve(anyString(), any());
        new PaymentRelayDispatcher(remote, relay, deliveries, relayStore, lifecycle, true)
                .recover();
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PAID");
    }

    @Test
    @DisplayName("미전달 승인 원문도 처리기한에 도달하면 보상대기로 전환하고 새 승인을 보내지 않는다")
    void expiredUnsentApprovalNeverStartsPayment() {
        String number = createRelay("unsent", true).number();
        dispatchPaymentPreparation(number);
        var delivery = acceptApproval(number);
        advanceClockToProcessingDeadline(number);
        relayDispatcher.dispatch(delivery);
        verify(remote, never()).approve(anyString(), any());
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("COMPENSATION_PENDING");
        assertThat(available(501)).isEqualTo(20);
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment_relay_refund", Long.class))
                .isZero();
    }

    @Test
    @DisplayName("만료 후 승인 중복은 주문을 복구하지 않고 환불 요청과 outbox를 한 번 저장한다")
    void lateApprovalRequestsRefundOnce() {
        String number = createRelay("late", true).number();
        dispatchPaymentPreparation(number);
        acceptApproval(number);
        advanceClockToProcessingDeadline(number);
        var fact = approvedPayment(number);
        assertThat(relay.applyPaymentApproval(fact)).isTrue();
        assertThat(relay.applyPaymentApproval(fact)).isFalse();
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("COMPENSATION_PENDING");
        assertThat(relay.state(MEMBER_A, number).refundStatus()).isEqualTo("REQUESTED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT refund_request_id FROM core_refund_intent", String.class))
                .matches("[0-9a-f-]{36}");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM event_outbox WHERE event_type='RefundRequested' AND topic='commerce.refund.requests.v1'",
                                Long.class))
                .isEqualTo(1);
        assertThat(available(501)).isEqualTo(20);
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
    }

    @Test
    @DisplayName("늦은 승인의 보상 요청을 기록하지 못하면 주문은 승인 확인 중으로 남고 재고와 쿠폰 예약이 유지된다")
    void rollsBackLateApprovalWhenOutboxFails() {
        String number = createRelay("rollback", true).number();
        dispatchPaymentPreparation(number);
        acceptApproval(number);
        advanceClockToProcessingDeadline(number);
        EventOutbox target =
                org.springframework.test.util.AopTestUtils.getUltimateTargetObject(outbox);
        doThrow(new IllegalStateException("outbox 저장 실패"))
                .when(target)
                .append(eq("commerce.refund.requests.v1"), any());
        assertThatThrownBy(() -> relay.applyPaymentApproval(approvedPayment(number)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(groups.findById(paymentGroupId(number)).orElseThrow().getStatus().name())
                .isEqualTo("PAYMENT_CONFIRMING");
        assertThat(reserved(501)).isEqualTo(2);
        assertThat(couponStatus()).isEqualTo("RESERVED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment_relay_refund", Long.class))
                .isZero();
    }

    @Test
    @DisplayName("승인과 처리기한이 경합하면 보상 요청 한 건과 예약 단일 해제에 수렴한다")
    void expiryAndApprovalSerializeAtBoundary() throws Exception {
        String number = createRelay("race", true).number();
        dispatchPaymentPreparation(number);
        acceptApproval(number);
        advanceClockToProcessingDeadline(number);
        var fact = approvedPayment(number);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a =
                    pool.submit(
                            () -> {
                                start.await();
                                return relay.applyPaymentApproval(fact);
                            });
            var b =
                    pool.submit(
                            () -> {
                                start.await();
                                return lifecycle.processPaymentDeadlineIfDue(
                                        paymentGroupId(number));
                            });
            start.countDown();
            assertThat(a.get(15, TimeUnit.SECONDS)).isTrue();
            b.get(15, TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM core_refund_intent", Long.class))
                .isEqualTo(1);
        assertThat(available(501)).isEqualTo(20);
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
    }

    @Test
    @DisplayName("준비된 PENDING 주문은 취소할 수 있고 Payment에 종료 요청이나 승인을 보내지 않는다")
    void preparedOrderCanCancelWithoutPaymentClosureContract() {
        String number = createRelay("cancel", true).number();
        dispatchPaymentPreparation(number);
        lifecycle.cancel(MEMBER_A, number);
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("CANCELLED");
        assertThatThrownBy(() -> acceptApproval(number))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
        verify(remote, never()).approve(anyString(), any());
        assertThat(available(501)).isEqualTo(20);
    }

    @Test
    @DisplayName("승인 응답이 UNKNOWN이어도 기한 전 조회에서 승인되면 보상 없이 PAID가 된다")
    void unknownApprovalResolvesToPaidBeforeDeadline() {
        String number = createRelay("unknown-paid", true).number();
        dispatchPaymentPreparation(number);
        doAnswer(
                        i -> {
                            remoteStatus = "UNKNOWN";
                            return new Reply<>(
                                    200,
                                    true,
                                    new ApprovalResult(paymentId, "UNKNOWN", null, null),
                                    null,
                                    null);
                        })
                .when(remote)
                .approve(anyString(), any());
        var delivery = acceptApproval(number);
        relayDispatcher.dispatch(delivery);
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PROCESSING");
        assertThat(relay.state(MEMBER_A, number).compensation()).isNull();
        remoteStatus = "APPROVED";
        approvedAt = Instant.now();
        relayDispatcher.dispatch(deliveries.get(delivery.requestId()));
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM core_refund_intent", Long.class))
                .isZero();
        assertThat(couponStatus()).isEqualTo("USED");
        verify(remote, times(1)).approve(anyString(), any());
    }

    @Test
    @DisplayName("UNKNOWN이 처리 기한까지 이어지면 보상 대기로 바꾸고 보상 요청을 한 번만 만든다")
    void unknownPastDeadlineCompensatesOnce() {
        String number = createRelay("unknown-deadline", true).number();
        dispatchPaymentPreparation(number);
        var delivery = acceptApproval(number);
        relayDispatcher.dispatch(delivery);
        remoteStatus = "UNKNOWN";
        relayDispatcher.dispatch(deliveries.get(delivery.requestId()));
        advanceClockToProcessingDeadline(number);
        relayDispatcher.dispatch(deliveries.get(delivery.requestId()));
        relayDispatcher.dispatch(deliveries.get(delivery.requestId()));
        assertThat(lifecycle.processPaymentDeadlineIfDue(paymentGroupId(number))).isFalse();
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("COMPENSATION_PENDING");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM core_refund_intent WHERE purpose='SYSTEM_COMPENSATION'",
                                Long.class))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM event_outbox WHERE event_type='RefundRequested'",
                                Long.class))
                .isEqualTo(1);
        verify(remote, times(1)).approve(anyString(), any());
    }

    void declineNextApproval() {
        doAnswer(
                        i -> {
                            // Payment는 거절을 확정하면 결제를 CREATED로 되돌리고 결제창을 비운다.
                            remoteStatus = "CREATED";
                            remotePgOrderId = null;
                            return new Reply<>(
                                    422,
                                    false,
                                    new ApprovalResult(
                                            paymentId, "DECLINED", "REJECT_CARD_PAYMENT", "거절"),
                                    "DECLINED",
                                    null);
                        })
                .when(remote)
                .approve(anyString(), any());
    }

    void unknownNextApproval() {
        doAnswer(
                        i -> {
                            remoteStatus = "UNKNOWN";
                            return new Reply<>(
                                    200,
                                    true,
                                    new ApprovalResult(paymentId, "UNKNOWN", null, null),
                                    null,
                                    null);
                        })
                .when(remote)
                .approve(anyString(), any());
    }

    long approvalDeliveries(String number) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_delivery_request WHERE payment_group_id=? AND kind='APPROVAL'",
                Long.class,
                paymentGroupId(number));
    }

    int lookups(String number) {
        return (int)
                mockingDetails(remote).getInvocations().stream()
                        .filter(
                                i ->
                                        i.getMethod().getName().equals("get")
                                                && number.equals(i.getArgument(0)))
                        .count();
    }

    String groupStatus(String number) {
        return groups.findById(paymentGroupId(number)).orElseThrow().getStatus().name();
    }

    void approveNext() {
        doAnswer(
                        i -> {
                            remoteStatus = "APPROVED";
                            approvedAt = Instant.now();
                            return new Reply<>(
                                    200,
                                    true,
                                    new ApprovalResult(paymentId, "APPROVED", null, null),
                                    null,
                                    null);
                        })
                .when(remote)
                .approve(anyString(), any());
    }

    void reopenCheckout(String number, String pgOrderId) {
        doAnswer(
                        i -> {
                            remotePgOrderId = pgOrderId;
                            return new Reply<>(
                                    201,
                                    true,
                                    new Checkout(
                                            pgOrderId,
                                            "TOSS",
                                            remoteCreate.amount(),
                                            remoteCreate.expiresAt()),
                                    null,
                                    null);
                        })
                .when(remote)
                .checkout(number);
        relayDispatcher.checkout(MEMBER_A, number);
    }

    long outboxCount(String type) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_outbox WHERE event_type=?", Long.class, type);
    }

    @Test
    @DisplayName("거절은 주문을 결제 대기로 되돌리고 예약을 유지하며 같은 주문의 새 결제창으로 재결제해 PAID가 된다")
    void declineReopensAndRetriesOnSameOrder() {
        String number = createRelay("retry", true).number();
        dispatchPaymentPreparation(number);
        declineNextApproval();
        var first = acceptApproval(number);
        relayDispatcher.dispatch(first);
        relayDispatcher.dispatch(deliveries.get(first.requestId()));
        var state = relay.state(MEMBER_A, number);
        assertThat(state.orderStatus()).isEqualTo("PENDING");
        assertThat(state.paymentStatus()).isEqualTo("DECLINED");
        assertThat(state.pgOrderId()).isNull();
        assertThat(state.processingExpiresAt()).isNull();
        assertThat(
                        jdbc.queryForList(
                                "SELECT status FROM orders WHERE payment_group_id=?",
                                String.class,
                                paymentGroupId(number)))
                .containsOnly("PENDING_PAYMENT");
        assertThat(reserved(501)).isEqualTo(2);
        assertThat(couponStatus()).isEqualTo("RESERVED");
        assertThat(outboxCount("PaymentFailed")).isZero();
        assertThat(deliveries.get(first.requestId()).status()).isEqualTo("FAILED");
        reopenCheckout(number, number + "-2");
        assertThat(relay.state(MEMBER_A, number).paymentStatus()).isEqualTo("CREATED");
        approveNext();
        var second = relay.acceptApproval(MEMBER_A, number, "approval-2", approvalRequest());
        assertThat(second.requestId()).isNotEqualTo(first.requestId());
        relayDispatcher.dispatch(second);
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PAID");
        assertThat(available(501)).isEqualTo(18);
        assertThat(reserved(501)).isZero();
        assertThat(couponStatus()).isEqualTo("USED");
        assertThat(outboxCount("PaymentSucceeded")).isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM payment_delivery_request WHERE payment_group_id=? AND kind='APPROVAL'",
                                Long.class,
                                paymentGroupId(number)))
                .isEqualTo(2);
        verify(remote, times(2)).approve(anyString(), any());
    }

    @Test
    @DisplayName("거절된 시도의 인증 결과는 같은 키면 그 시도를 돌려주고 새 키나 새 결제창 뒤에는 승인으로 받지 않는다")
    void declinedAuthorizationCannotBeReused() {
        String number = createRelay("reuse", true).number();
        dispatchPaymentPreparation(number);
        var old = approvalRequest();
        declineNextApproval();
        var first = acceptApproval(number);
        relayDispatcher.dispatch(first);
        assertThat(relay.acceptApproval(MEMBER_A, number, "approval", old).requestId())
                .isEqualTo(first.requestId());
        assertThatThrownBy(() -> relay.acceptApproval(MEMBER_A, number, "reuse", old))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
        reopenCheckout(number, number + "-2");
        assertThatThrownBy(() -> relay.acceptApproval(MEMBER_A, number, "reuse-2", old))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PENDING");
        verify(remote, times(1)).approve(anyString(), any());
    }

    @Test
    @DisplayName("거절 뒤 원래 만료 시각이 지나면 EXPIRED가 되고 예약을 한 번만 해제한다")
    void declineThenExpiryReleasesOnce() {
        String number = createRelay("decline-expiry", true).number();
        dispatchPaymentPreparation(number);
        declineNextApproval();
        relayDispatcher.dispatch(acceptApproval(number));
        assertThat(reserved(501)).isEqualTo(2);
        doReturn(relay.state(MEMBER_A, number).expiresAt()).when(time).now();
        assertThat(lifecycle.processPaymentDeadlineIfDue(paymentGroupId(number))).isTrue();
        assertThat(lifecycle.processPaymentDeadlineIfDue(paymentGroupId(number))).isFalse();
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("EXPIRED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(reserved(501)).isZero();
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
        assertThat(outboxCount("OrderExpired")).isEqualTo(1);
        assertThat(outboxCount("PaymentFailed")).isZero();
        assertThatThrownBy(() -> relayDispatcher.checkout(MEMBER_A, number))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
        assertThatThrownBy(
                        () ->
                                relay.acceptApproval(
                                        MEMBER_A,
                                        number,
                                        "after-expiry",
                                        new Approval(
                                                MEMBER_A,
                                                "toss-key",
                                                remoteCreate.orderRef() + "-1",
                                                remoteCreate.amount())))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
    }

    @Test
    @DisplayName("원래 만료 시각이 지난 뒤 거절이 확정되면 같은 트랜잭션에서 EXPIRED로 끝내고 예약을 한 번 해제한다")
    void declineAfterOrderExpiryExpiresImmediately() {
        String number = createRelay("decline-late", true).number();
        dispatchPaymentPreparation(number);
        var delivery = acceptApproval(number);
        doReturn(relay.state(MEMBER_A, number).expiresAt()).when(time).now();
        relay.applyPaymentDecline(delivery, Map.of("status", "DECLINED"));
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("EXPIRED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM core_refund_intent", Long.class))
                .isZero();
    }

    @Test
    @DisplayName("202 응답 뒤 Payment가 거절을 확정해 결제창을 비우면 같은 승인을 다시 보내지 않고 결제 대기로 되돌린다")
    void declineAfterAcceptedIsDetectedByLookup() {
        String number = createRelay("decline-202", true).number();
        dispatchPaymentPreparation(number);
        var delivery = acceptApproval(number);
        relayDispatcher.dispatch(delivery);
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PROCESSING");
        remoteStatus = "CREATED";
        remotePgOrderId = null;
        relayDispatcher.dispatch(deliveries.get(delivery.requestId()));
        relayDispatcher.dispatch(deliveries.get(delivery.requestId()));
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PENDING");
        assertThat(relay.state(MEMBER_A, number).paymentStatus()).isEqualTo("DECLINED");
        assertThat(deliveries.get(delivery.requestId()).status()).isEqualTo("FAILED");
        assertThat(reserved(501)).isEqualTo(2);
        verify(remote, times(1)).approve(anyString(), any());
    }

    @Test
    @DisplayName("Payment가 결제를 전액 취소(CANCELED)했으면 재결제하지 않고 주문을 실패로 끝내 예약을 한 번 해제한다")
    void canceledPaymentClosesOrder() {
        String number = createRelay("canceled", true).number();
        dispatchPaymentPreparation(number);
        var delivery = acceptApproval(number);
        relayDispatcher.dispatch(delivery);
        remoteStatus = "CANCELED";
        relayDispatcher.dispatch(deliveries.get(delivery.requestId()));
        relayDispatcher.dispatch(deliveries.get(delivery.requestId()));
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("FAILED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
        assertThat(outboxCount("PaymentFailed")).isEqualTo(1);
        assertThatThrownBy(() -> relayDispatcher.checkout(MEMBER_A, number))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
        relay.applyPaymentApproval(approvedPayment(number));
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("FAILED");
        assertThat(
                        jdbc.queryForList(
                                "SELECT status FROM core_refund_intent WHERE payment_group_id=? AND purpose='SYSTEM_COMPENSATION'",
                                String.class,
                                paymentGroupId(number)))
                .containsExactly("REQUESTED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(reserved(501)).isZero();
    }

    @Test
    @DisplayName("앞 시도의 오래된 전달 객체로 다시 돌려도 진행 중인 다음 시도의 결제 상태를 거절로 덮지 않는다")
    void staleDeclinedDeliveryKeepsNextAttempt() {
        String number = createRelay("stale-attempt", true).number();
        dispatchPaymentPreparation(number);
        declineNextApproval();
        var first = acceptApproval(number);
        relayDispatcher.dispatch(first);
        reopenCheckout(number, number + "-2");
        var second = relay.acceptApproval(MEMBER_A, number, "approval-2", approvalRequest());
        String paymentStatus = relay.state(MEMBER_A, number).paymentStatus();
        String secondStatus = deliveries.get(second.requestId()).status();
        // first는 거절 전 스냅샷이라 terminal()이 false다. 재조회하면 Payment 조회 없이 멈춘다.
        int lookups = lookups(number);
        relayDispatcher.dispatch(first);
        verify(remote, times(lookups)).get(number);
        relay.applyPaymentDecline(first, Map.of("status", "DECLINED"));
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PROCESSING");
        assertThat(relay.state(MEMBER_A, number).paymentStatus())
                .isEqualTo(paymentStatus)
                .isNotEqualTo("DECLINED");
        assertThat(deliveries.get(second.requestId()).status()).isEqualTo(secondStatus);
        verify(remote, times(1)).approve(anyString(), any());
        approveNext();
        relayDispatcher.dispatch(second);
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PAID");
        verify(remote, times(2)).approve(anyString(), any());
    }

    @Test
    @DisplayName("전액 취소로 끝난 시도의 늦은 처리중 응답은 CANCELED 결제 상태를 APPROVING으로 덮지 않는다")
    void latePendingAfterCanceledKeepsCanceled() {
        String number = createRelay("late-pending-canceled", true).number();
        dispatchPaymentPreparation(number);
        var delivery = acceptApproval(number);
        relay.applyPaymentCancellation(delivery, Map.of("status", "CANCELED"));
        relay.recordDeliveryForRetry(delivery, Map.of("status", "PENDING"), "APPROVING");
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("FAILED");
        assertThat(relay.state(MEMBER_A, number).paymentStatus()).isEqualTo("CANCELED");
    }

    @Test
    @DisplayName("거절 뒤 새 결제창을 열면 앞 시도의 늦은 미확정 응답이 CREATED 결제 상태를 덮지 않는다")
    void latePendingAfterNewCheckoutKeepsCreated() {
        String number = createRelay("late-pending-checkout", true).number();
        dispatchPaymentPreparation(number);
        var delivery = acceptApproval(number);
        relay.applyPaymentDecline(delivery, Map.of("status", "DECLINED"));
        reopenCheckout(number, number + "-2");
        relay.recordDeliveryForRetry(delivery, Map.of("code", "UNKNOWN"), "UNKNOWN");
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PENDING");
        assertThat(relay.state(MEMBER_A, number).paymentStatus()).isEqualTo("CREATED");
    }

    @Test
    @DisplayName("같은 시도의 늦은 거절 처리는 이미 끝난 시도면 그 뒤 연 새 결제창 상태를 DECLINED로 덮지 않는다")
    void lateDuplicateDeclineKeepsNewCheckout() {
        String number = createRelay("late-decline", true).number();
        dispatchPaymentPreparation(number);
        var delivery = acceptApproval(number);
        relay.applyPaymentDecline(delivery, Map.of("status", "DECLINED"));
        reopenCheckout(number, number + "-2");
        assertThat(relay.state(MEMBER_A, number).paymentStatus()).isEqualTo("CREATED");
        relay.applyPaymentDecline(delivery, Map.of("status", "DECLINED"));
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PENDING");
        assertThat(relay.state(MEMBER_A, number).paymentStatus()).isEqualTo("CREATED");
        assertThat(relay.state(MEMBER_A, number).pgOrderId()).isEqualTo(number + "-2");
        assertThat(reserved(501)).isEqualTo(2);
    }

    @Test
    @DisplayName("승인 결과 UNKNOWN 뒤 처리 기한 전 PaymentApproved가 오면 보상 없이 PAID가 되고 쿠폰을 사용 처리한다")
    void unknownThenApprovedEventBeforeDeadline() {
        String number = createRelay("unknown-event", true).number();
        dispatchPaymentPreparation(number);
        unknownNextApproval();
        relayDispatcher.dispatch(acceptApproval(number));
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PROCESSING");
        assertThat(relay.applyPaymentApproval(approvedPayment(number))).isTrue();
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM core_refund_intent", Long.class))
                .isZero();
        assertThat(couponStatus()).isEqualTo("USED");
        assertThat(reserved(501)).isZero();
        assertThat(reserved(502)).isZero();
    }

    @Test
    @DisplayName("승인 결과 UNKNOWN 뒤 Payment가 결제를 CREATED로 되돌리고 결제창을 비우면 결제 대기로 되돌리고 예약을 유지한다")
    void unknownThenRevertedToCreatedReopens() {
        String number = createRelay("unknown-reverted", true).number();
        dispatchPaymentPreparation(number);
        unknownNextApproval();
        var delivery = acceptApproval(number);
        relayDispatcher.dispatch(delivery);
        // Payment가 결과 불명 시도를 ABORTED·EXPIRED로 종결하면 결제를 CREATED로 되돌린다.
        remoteStatus = "CREATED";
        remotePgOrderId = null;
        relayDispatcher.dispatch(delivery);
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PENDING");
        assertThat(reserved(501)).isEqualTo(2);
        assertThat(couponStatus()).isEqualTo("RESERVED");
        assertThat(outboxCount("PaymentFailed")).isZero();
        verify(remote, times(1)).approve(anyString(), any());
    }

    @Test
    @DisplayName("승인 미전송 503 뒤 결제창이 비워진 CREATED가 조회되면 결제 대기로 되돌려 재결제할 수 있다")
    void unsentApprovalReopensForRetry() {
        String number = createRelay("unsent", true).number();
        dispatchPaymentPreparation(number);
        doAnswer(
                        i -> {
                            // PG에 보내지 못한 시도도 Payment는 결제를 CREATED로 되돌리고 결제창을 비운다.
                            remoteStatus = "CREATED";
                            remotePgOrderId = null;
                            return new Reply<>(503, false, null, "PG_UNAVAILABLE", null);
                        })
                .when(remote)
                .approve(anyString(), any());
        var delivery = acceptApproval(number);
        relayDispatcher.dispatch(delivery);
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PROCESSING");
        relayDispatcher.dispatch(delivery);
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PENDING");
        assertThat(reserved(501)).isEqualTo(2);
        verify(remote, times(1)).approve(anyString(), any());
        reopenCheckout(number, number + "-2");
        approveNext();
        relayDispatcher.dispatch(
                relay.acceptApproval(MEMBER_A, number, "approval-2", approvalRequest()));
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PAID");
    }

    @Test
    @DisplayName("거절로 결제 대기가 된 주문을 구매자가 취소하면 CANCELLED가 되고 예약·쿠폰을 한 번 해제한다")
    void declinedOrderCanBeCancelledByBuyer() {
        String number = createRelay("decline-cancel", true).number();
        dispatchPaymentPreparation(number);
        declineNextApproval();
        relayDispatcher.dispatch(acceptApproval(number));
        lifecycle.cancel(MEMBER_A, number);
        assertThat(groupStatus(number)).isEqualTo("CANCELLED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(reserved(501)).isZero();
        assertThat(reserved(502)).isZero();
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
        assertThat(outboxCount("OrderCancelled")).isEqualTo(1);
        assertThat(outboxCount("PaymentFailed")).isZero();
    }

    @Test
    @DisplayName("거절 뒤 재결제가 다시 거절돼도 같은 주문으로 또 재결제해 PAID가 된다")
    void repeatedDeclinesThenPaid() {
        String number = createRelay("decline-twice", true).number();
        dispatchPaymentPreparation(number);
        declineNextApproval();
        relayDispatcher.dispatch(acceptApproval(number));
        reopenCheckout(number, number + "-2");
        relayDispatcher.dispatch(
                relay.acceptApproval(MEMBER_A, number, "approval-2", approvalRequest()));
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PENDING");
        assertThat(reserved(501)).isEqualTo(2);
        reopenCheckout(number, number + "-3");
        approveNext();
        relayDispatcher.dispatch(
                relay.acceptApproval(MEMBER_A, number, "approval-3", approvalRequest()));
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PAID");
        assertThat(reserved(501)).isZero();
        assertThat(couponStatus()).isEqualTo("USED");
        assertThat(approvalDeliveries(number)).isEqualTo(3);
        assertThat(outboxCount("PaymentFailed")).isZero();
        verify(remote, times(3)).approve(anyString(), any());
    }

    @Test
    @DisplayName("같은 승인 요청 키에 다른 본문을 보내면 CONFLICT로 거절하고 새 전달을 만들지 않는다")
    void sameApprovalKeyWithDifferentBodyConflicts() {
        String number = createRelay("same-key", true).number();
        dispatchPaymentPreparation(number);
        var first = acceptApproval(number);
        assertThatThrownBy(
                        () ->
                                relay.acceptApproval(
                                        MEMBER_A,
                                        number,
                                        "approval",
                                        new Approval(
                                                MEMBER_A,
                                                "other-key",
                                                remotePgOrderId,
                                                remoteCreate.amount())))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class)
                .hasMessage("기존 중계 요청과 입력이 다릅니다.")
                .extracting(e -> ((com.shoppinglive.common.core.BusinessException) e).errorCode())
                .isEqualTo(com.shoppinglive.common.core.ErrorCode.CONFLICT);
        assertThat(approvalDeliveries(number)).isEqualTo(1);
        // 거절된 시도의 키로 새 결제창 본문을 보내면 새 키가 필요하다고 구분해 알린다.
        relay.applyPaymentDecline(first, Map.of("status", "DECLINED"));
        reopenCheckout(number, number + "-2");
        assertThatThrownBy(
                        () -> relay.acceptApproval(MEMBER_A, number, "approval", approvalRequest()))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class)
                .hasMessage("거절된 승인 시도의 키입니다. 재결제는 새 X-Idempotency-Key로 요청해 주세요.")
                .extracting(e -> ((com.shoppinglive.common.core.BusinessException) e).errorCode())
                .isEqualTo(com.shoppinglive.common.core.ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("거절로 결제 대기가 된 주문에 PaymentApproved가 오면 정상 흐름에선 도달할 수 없으므로 충돌 예외로 소비 재시도·DLT에 맡긴다")
    void approvedFactOnReopenedOrderConflicts() {
        String number = createRelay("reopened-approved", true).number();
        dispatchPaymentPreparation(number);
        declineNextApproval();
        relayDispatcher.dispatch(acceptApproval(number));
        // Payment는 거절을 확정한 시도를 승인하지 않는다. 이 사실이 오면 계약 위반이라 조용히 반영하지 않는다.
        assertThatThrownBy(() -> relay.applyPaymentApproval(approvedPayment(number)))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class)
                .extracting(e -> ((com.shoppinglive.common.core.BusinessException) e).errorCode())
                .isEqualTo(com.shoppinglive.common.core.ErrorCode.CONFLICT);
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PENDING");
        assertThat(reserved(501)).isEqualTo(2);
        assertThat(couponStatus()).isEqualTo("RESERVED");
        assertThat(outboxCount("PaymentSucceeded")).isZero();
    }

    @Test
    @DisplayName("늦은 승인 환불 성공 중복은 기록만 완료하며 만료 주문과 재고를 다시 바꾸지 않는다")
    void refundSuccessRecordsOnceWithoutChangingExpiredOrder() {
        String number = createRelay("refund", true).number();
        dispatchPaymentPreparation(number);
        doReturn(groups.findById(paymentGroupId(number)).orElseThrow().getExpiresAt())
                .when(time)
                .now();
        lifecycle.processPaymentDeadlineIfDue(paymentGroupId(number));
        jdbc.update(
                "INSERT INTO payment_relay_refund(refund_request_id,payment_group_id,remote_payment_id,amount,reason,status,approved_at,requested_at) VALUES('late-7001',?,7001,9000,'LATE_APPROVAL','REQUESTED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                paymentGroupId(number));
        var items =
                remoteCreate.sellerAmounts().stream()
                        .map(s -> new RefundItem(s.sellerOrderNumber(), s.amount()))
                        .toList();
        var success =
                new RefundSucceeded(8001, "late-7001", "LATE_APPROVAL", items, 9000, Instant.now());
        assertThat(relay.refundSucceeded(number, success)).isTrue();
        assertThat(relay.refundSucceeded(number, success)).isFalse();
        assertThat(relay.state(MEMBER_A, number).refundStatus()).isEqualTo("SUCCEEDED");
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("EXPIRED");
        assertThat(available(501)).isEqualTo(20);
        assertThatThrownBy(
                        () ->
                                relay.refundFailed(
                                        number,
                                        new RefundFailed(
                                                8001, "late-7001", "LATE_APPROVAL", "REJECTED")))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
    }

    @Test
    @DisplayName("예상 금액이 계산한 결제액과 다르면 주문 생성과 재고 예약이 롤백된다")
    void rejectedAmountRollsBackWholeOrder() {
        assertThatThrownBy(
                        () ->
                                relay.create(
                                        MEMBER_A,
                                        "bad",
                                        new RelayOrderRequest(
                                                List.of(new CreateOrderSheetRequest.Item(501L, 2)),
                                                null,
                                                "구매자",
                                                "01012345678",
                                                1L,
                                                null,
                                                null)))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment_group", Long.class)).isZero();
        assertThat(reserved(501)).isZero();
    }

    @Test
    @DisplayName("공개 주문서와 승인 API는 본인 JWT를 쓰고 다른 회원 조회를 거절한다")
    void publicApiUsesAuthenticatedBuyerAndPublishesProcessingDeadline() throws Exception {
        var body =
                new RelayOrderRequest(
                        List.of(new CreateOrderSheetRequest.Item(501L, 2)),
                        null,
                        "구매자",
                        "01012345678",
                        8000L,
                        null,
                        null);
        var response =
                mvc.perform(
                                post("/v1/order-sheets")
                                        .header("Authorization", bearer(MEMBER_A))
                                        .header("X-Idempotency-Key", "api")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(mapper.writeValueAsString(body)))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.payment.orderStatus").value("PENDING"))
                        .andReturn();
        String number =
                mapper.readTree(response.getResponse().getContentAsString())
                        .path("order")
                        .path("orderNumber")
                        .asText();
        mvc.perform(
                        get("/v1/order-sheets/{number}", number)
                                .header("Authorization", bearer(MEMBER_B)))
                .andExpect(status().isNotFound());
        mvc.perform(
                        post("/v1/order-sheets/{number}/payment/approval", number)
                                .header("Authorization", bearer(MEMBER_A))
                                .header("X-Idempotency-Key", "api-approval")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"paymentKey\":\"key\",\"pgOrderId\":\""
                                                + number
                                                + "-1\",\"amount\":8000}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.orderStatus").value("PROCESSING"))
                .andExpect(jsonPath("$.processingExpiresAt").isNotEmpty());
    }

    @Test
    @DisplayName("주문서 조회 응답의 order.createdAt은 주문서를 만든 시각이다")
    void orderSheetViewIncludesCreatedAt() throws Exception {
        String number = createRelay("created-at", false).number();
        var createdAt =
                groups.findByGroupNumberAndMemberId(number, MEMBER_A).orElseThrow().getCreatedAt();
        var response =
                mvc.perform(
                                get("/v1/order-sheets/{number}", number)
                                        .header("Authorization", bearer(MEMBER_A)))
                        .andExpect(status().isOk())
                        .andReturn();
        String responseCreatedAt =
                mapper.readTree(response.getResponse().getContentAsString())
                        .path("order")
                        .path("createdAt")
                        .asText();
        assertThat(createdAt).isNotNull();
        assertThat(Instant.parse(responseCreatedAt)).isEqualTo(createdAt);
    }

    @Test
    @DisplayName("다른 판매자의 쿠폰을 적용하면 전체 주문과 선점을 롤백한다")
    void rejectsCouponFromAnotherSeller() {
        assertThatThrownBy(
                        () ->
                                relay.create(
                                        MEMBER_A,
                                        "wrong-seller",
                                        new RelayOrderRequest(
                                                List.of(new CreateOrderSheetRequest.Item(502L, 1)),
                                                null,
                                                "구매자",
                                                "01012345678",
                                                1000L,
                                                COUPON,
                                                502L)))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment_group", Long.class)).isZero();
        assertThat(reserved(502)).isZero();
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
    }

    @Test
    @DisplayName("환불 금액 불일치는 기록하지 않고 확정 실패 중복은 한 번만 반영한다")
    void validatesRefundResultAndRecordsFailure() {
        String number = createRelay("refund-failed", true).number();
        dispatchPaymentPreparation(number);
        doReturn(groups.findById(paymentGroupId(number)).orElseThrow().getExpiresAt())
                .when(time)
                .now();
        lifecycle.processPaymentDeadlineIfDue(paymentGroupId(number));
        jdbc.update(
                "INSERT INTO payment_relay_refund(refund_request_id,payment_group_id,remote_payment_id,amount,reason,status,approved_at,requested_at) VALUES('late-7001',?,7001,9000,'LATE_APPROVAL','REQUESTED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                paymentGroupId(number));
        assertThatThrownBy(
                        () ->
                                relay.refundSucceeded(
                                        number,
                                        new RefundSucceeded(
                                                8001,
                                                "late-7001",
                                                "LATE_APPROVAL",
                                                List.of(),
                                                1,
                                                Instant.now())))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
        assertThat(relay.state(MEMBER_A, number).refundStatus()).isEqualTo("REQUESTED");
        var failure = new RefundFailed(8001, "late-7001", "LATE_APPROVAL", "REJECTED");
        assertThat(relay.refundFailed(number, failure)).isTrue();
        assertThat(relay.refundFailed(number, failure)).isFalse();
        assertThat(relay.state(MEMBER_A, number).refundStatus()).isEqualTo("FAILED");
        assertThat(available(501)).isEqualTo(20);
    }

    @Test
    @DisplayName("준비 응답 유실은 같은 생성 원문을 다시 보내고 PENDING 기한을 보존한다")
    void lostPreparationResponseReusesOriginal() {
        String number = createRelay("prepare-lost", false).number();
        var before = relay.state(MEMBER_A, number);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(
                        i -> {
                            Create body = i.getArgument(0);
                            if (calls.getAndIncrement() == 0) {
                                remoteCreate = body;
                                remotePgOrderId = body.orderRef() + "-1";
                                throw new ResourceAccessException("생성 응답 유실");
                            }
                            assertThat(body).isEqualTo(remoteCreate);
                            return new Reply<>(
                                    200,
                                    true,
                                    new Created(
                                            paymentId,
                                            "CREATED",
                                            remotePgOrderId,
                                            "TOSS",
                                            body.amount(),
                                            body.expiresAt()),
                                    null,
                                    null);
                        })
                .when(remote)
                .create(any());
        dispatchPaymentPreparation(number);
        assertThat(relay.state(MEMBER_A, number).paymentId()).isNull();
        var original = deliveries.findDelivery(paymentGroupId(number), "PREPARE").requestId();
        dispatchPaymentPreparation(number);
        assertThat(deliveries.findDelivery(paymentGroupId(number), "PREPARE").requestId())
                .isEqualTo(original);
        assertThat(relay.state(MEMBER_A, number).expiresAt()).isEqualTo(before.expiresAt());
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PENDING");
        assertThat(relay.state(MEMBER_A, number).paymentId()).isEqualTo(paymentId);
    }

    @Test
    @DisplayName("새 결제창을 받으면 이전 pgOrderId 승인은 거절하고 현재 결제창만 접수한다")
    void newCheckoutRejectsStaleApproval() {
        String number = createRelay("checkout", false).number();
        dispatchPaymentPreparation(number);
        var old = approvalRequest();
        doAnswer(
                        i -> {
                            remotePgOrderId = number + "-2";
                            return new Reply<>(
                                    201,
                                    true,
                                    new Checkout(
                                            remotePgOrderId,
                                            "TOSS",
                                            remoteCreate.amount(),
                                            remoteCreate.expiresAt()),
                                    null,
                                    null);
                        })
                .when(remote)
                .checkout(number);
        var state = relayDispatcher.checkout(MEMBER_A, number);
        assertThat(state.pgOrderId()).isEqualTo(number + "-2");
        assertThatThrownBy(() -> relay.acceptApproval(MEMBER_A, number, "stale", old))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PENDING");
        acceptApproval(number);
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PROCESSING");
    }

    @Test
    @DisplayName("조회 대기 중 처리기한이 지나면 새 승인 HTTP를 보내지 않고 보상대기로 전환한다")
    void expiresWhileLookupWaits() {
        String number = createRelay("lookup-deadline", false).number();
        dispatchPaymentPreparation(number);
        var delivery = acceptApproval(number);
        doAnswer(
                        i -> {
                            advanceClockToProcessingDeadline(number);
                            return new Reply<>(
                                    200,
                                    true,
                                    new Lookup(
                                            paymentId,
                                            "CREATED",
                                            remoteCreate.amount(),
                                            0,
                                            remotePgOrderId,
                                            "TOSS",
                                            null),
                                    null,
                                    null);
                        })
                .when(remote)
                .get(number);
        relayDispatcher.dispatch(delivery);
        verify(remote, never()).approve(anyString(), any());
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("COMPENSATION_PENDING");
        assertThat(available(501)).isEqualTo(20);
    }

    @Test
    @DisplayName("수수료 설정이 없으면 신규 중계 주문·재고선점·전달원문을 모두 롤백한다")
    void missingCommissionRateRollsBackCreation() {
        var target = org.springframework.test.util.AopTestUtils.getUltimateTargetObject(relay);
        org.springframework.test.util.ReflectionTestUtils.setField(target, "commissionRate", "");
        try {
            assertThatThrownBy(() -> createRelay("missing-rate", false))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("commerce.commission-rate");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_group", Integer.class))
                    .isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM seller_order", Integer.class))
                    .isZero();
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM payment_delivery_request", Integer.class))
                    .isZero();
            assertThat(available(501)).isEqualTo(20);
            assertThat(reserved(501)).isZero();
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(
                    target, "commissionRate", "0.1250");
        }
    }

    @Test
    @DisplayName("준비된 PENDING 주문도 추가 사용자 요청 없이 만료 배치가 선점과 쿠폰을 한 번 해제한다")
    void preparedPendingExpiresByScheduler() {
        String number = createRelay("prepared-scheduler", true).number();
        dispatchPaymentPreparation(number);
        jdbc.update(
                "UPDATE payment_group SET expires_at=CURRENT_TIMESTAMP-INTERVAL '1 second' WHERE group_number=?",
                number);
        expiryScheduler.run();
        expiryScheduler.run();
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("EXPIRED");
        assertThat(available(501)).isEqualTo(20);
        assertThat(reserved(501)).isZero();
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
        verify(remote, never()).get(anyString());
        verify(remote, never()).approve(anyString(), any());
    }

    @Test
    @DisplayName("연결 풀 크기만큼 동시에 접수해도 내부 guard 준비에 추가 연결을 기다리지 않고 원자적으로 생성한다")
    void concurrentCreationDoesNotRequireNestedGuardConnection() throws Exception {
        var barrier = new CyclicBarrier(3);
        doAnswer(
                        i -> {
                            assertThat(
                                            TransactionSynchronizationManager
                                                    .isActualTransactionActive())
                                    .isTrue();
                            barrier.await(15, TimeUnit.SECONDS);
                            return i.callRealMethod();
                        })
                .when(transactionalSheets)
                .createForPayment(anyString(), anyString(), any(), any());
        var members = List.of(MEMBER_A, MEMBER_B, "55555555-5555-4555-8555-555555555555");
        var orderRequest =
                new RelayOrderRequest(
                        List.of(new CreateOrderSheetRequest.Item(501L, 1)),
                        null,
                        "구매자",
                        "01012345678",
                        4000L,
                        null,
                        null);
        try (var workers = Executors.newFixedThreadPool(3)) {
            List<Future<PaymentRelayService.Creation>> requests = new ArrayList<>();
            for (String member : members) {
                requests.add(
                        workers.submit(() -> relay.create(member, "concurrent", orderRequest)));
            }
            for (var request : requests) {
                assertThat(request.get(20, TimeUnit.SECONDS).created()).isTrue();
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_group", Integer.class))
                .isEqualTo(3);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM payment_delivery_request WHERE kind='PREPARE'",
                                Integer.class))
                .isEqualTo(3);
        assertThat(available(501)).isEqualTo(17);
        assertThat(reserved(501)).isEqualTo(3);
        verify(remote, never()).create(any());
    }

    @Test
    @DisplayName("늦은 생성 응답이 돌아와도 이미 저장한 새 결제창을 원래 결제창으로 되돌리지 않는다")
    void latePreparationDoesNotRestoreStaleCheckout() {
        String number = createRelay("late-prepare", false).number();
        dispatchPaymentPreparation(number);
        var delivery = deliveries.findDelivery(paymentGroupId(number), "PREPARE");
        var original =
                new Created(
                        paymentId,
                        "CREATED",
                        remotePgOrderId,
                        "TOSS",
                        remoteCreate.amount(),
                        remoteCreate.expiresAt());
        relay.checkout(
                MEMBER_A,
                number,
                new Checkout(
                        number + "-2", "TOSS", remoteCreate.amount(), remoteCreate.expiresAt()));
        relay.recordPreparedPayment(delivery, original);
        assertThat(relay.state(MEMBER_A, number).pgOrderId()).isEqualTo(number + "-2");
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("늦은202는 확정 거절 표시를 되돌리지 않고 결제 대기와 예약을 유지한다")
    void delayedPendingDoesNotRegressConfirmedDecline() {
        String number = createRelay("late-pending", false).number();
        dispatchPaymentPreparation(number);
        var delivery = acceptApproval(number);
        relay.applyPaymentDecline(delivery, java.util.Map.of("status", "DECLINED"));
        relay.recordDeliveryForRetry(delivery, java.util.Map.of("status", "PENDING"), "PENDING");
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("PENDING");
        assertThat(relay.state(MEMBER_A, number).paymentStatus()).isEqualTo("DECLINED");
        assertThat(deliveries.findDelivery(paymentGroupId(number), "APPROVAL").status())
                .isEqualTo("FAILED");
        assertThat(reserved(501)).isEqualTo(2);
    }

    @Test
    @DisplayName("새 활성 주문은 JWT 본인만 복구하고 재조회해도 기한·전달 원문을 바꾸지 않는다")
    void recoversOwnedActiveOrderWithoutRestartingPayment() throws Exception {
        mvc.perform(get("/v1/order-sheets/active")).andExpect(status().isUnauthorized());
        mvc.perform(get("/v1/order-sheets/active").header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isNoContent());
        String number = createRelay("active", false).number();
        dispatchPaymentPreparation(number);
        var before = relay.state(MEMBER_A, number);
        var delivery = acceptApproval(number);
        mvc.perform(get("/v1/order-sheets/active").header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("order.orderNumber").value(number))
                .andExpect(jsonPath("payment.orderStatus").value("PROCESSING"));
        mvc.perform(get("/v1/order-sheets/active").header("Authorization", bearer(MEMBER_B)))
                .andExpect(status().isNoContent());
        assertThat(relay.state(MEMBER_A, number).expiresAt()).isEqualTo(before.expiresAt());
        assertThat(deliveries.findDelivery(paymentGroupId(number), "APPROVAL").requestId())
                .isEqualTo(delivery.requestId());
        verify(remote, never()).get(anyString());
        verify(remote, never()).approve(anyString(), any());
    }

    @Test
    @DisplayName("활성 조회의 처리기한 경계는 보상대기로 바꾸고 예약을 한 번 해제한다")
    void activeLookupReleasesReservationsOnceAtApprovalDeadline() throws Exception {
        String number = createRelay("active-expiry", true).number();
        dispatchPaymentPreparation(number);
        acceptApproval(number);
        advanceClockToProcessingDeadline(number);
        mvc.perform(get("/v1/order-sheets/active").header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isNoContent());
        mvc.perform(get("/v1/order-sheets/active").header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isNoContent());
        assertThat(relay.state(MEMBER_A, number).orderStatus()).isEqualTo("COMPENSATION_PENDING");
        assertThat(available(501)).isEqualTo(20);
        assertThat(reserved(501)).isZero();
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
    }

    @ParameterizedTest(name = "정책 {0}")
    @ValueSource(ints = {1, 2})
    @DisplayName("이전 미연결 진행중 내부 주문은 활성 없음으로 숨기지 않고 재정합 필요409를 반환한다")
    void activeReadReportsUnlinkedHistoricalOrder(int policy) throws Exception {
        var old = createOrderSheet(1);
        jdbc.update(
                "UPDATE payment_group SET policy_version=? WHERE id=?",
                policy,
                paymentGroupId(old.orderNumber()));
        mvc.perform(get("/v1/order-sheets/active").header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isConflict());
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM payment_delivery_request", Integer.class))
                .isZero();
        assertThat(
                        groups.findById(paymentGroupId(old.orderNumber()))
                                .orElseThrow()
                                .getStatus()
                                .name())
                .isEqualTo("PENDING_PAYMENT");
        assertThat(reserved(501)).isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT policy_version FROM payment_group WHERE id=?",
                                Integer.class,
                                paymentGroupId(old.orderNumber())))
                .isEqualTo(policy);
    }

    @Test
    @DisplayName("구매자 단일 상품 견적은 실제 SKU를 명시하며 새 주문서가 가격·판매를 재검증한다")
    void resolvesActualSingleSkuWithoutIdentityGuess() throws Exception {
        mvc.perform(
                        get("/v1/orders/checkout")
                                .param("productId", "102")
                                .param("quantity", "2")
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("productId").value(102))
                .andExpect(jsonPath("skuId").value(502))
                .andExpect(jsonPath("salesId").value(502))
                .andExpect(jsonPath("payableAmount").value(6000));
        jdbc.update("UPDATE sku SET price=3500 WHERE id=502");
        assertThatThrownBy(
                        () ->
                                relay.create(
                                        MEMBER_A,
                                        "stale-quote",
                                        new RelayOrderRequest(
                                                List.of(new CreateOrderSheetRequest.Item(502L, 2)),
                                                null,
                                                "구매자",
                                                "01012345678",
                                                6000L,
                                                null,
                                                null)))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
        assertThat(reserved(502)).isZero();
        jdbc.update("UPDATE product SET sale_enabled=FALSE WHERE id=102");
        mvc.perform(
                        get("/v1/orders/checkout")
                                .param("productId", "102")
                                .param("quantity", "2")
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("skuId").value(502))
                .andExpect(jsonPath("orderable").value(false));
        assertThatThrownBy(
                        () ->
                                relay.create(
                                        MEMBER_A,
                                        "stopped-quote",
                                        new RelayOrderRequest(
                                                List.of(new CreateOrderSheetRequest.Item(502L, 2)),
                                                null,
                                                "구매자",
                                                "01012345678",
                                                7000L,
                                                null,
                                                null)))
                .isInstanceOf(com.shoppinglive.common.core.BusinessException.class);
        assertThat(reserved(502)).isZero();
    }

    @Test
    @DisplayName("구매자 SKU 식별은 복수 SKU와 삭제 상품을 기존 정책대로 거절하고 선점하지 않는다")
    void singleSkuLookupKeepsMultipleAndDeletedProductRules() throws Exception {
        mvc.perform(
                        get("/v1/orders/checkout")
                                .param("productId", "101")
                                .param("quantity", "1")
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isConflict());
        jdbc.update(
                "UPDATE product SET sale_enabled=FALSE, deleted_at=CURRENT_TIMESTAMP WHERE id=102");
        mvc.perform(
                        get("/v1/orders/checkout")
                                .param("productId", "102")
                                .param("quantity", "1")
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isNotFound());
        assertThat(reserved(501)).isZero();
        assertThat(reserved(502)).isZero();
    }
}
