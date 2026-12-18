package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shoppinglive.payment.client.toss.TossPayment;
import com.shoppinglive.payment.client.toss.TossPaymentsClient;
import com.shoppinglive.payment.client.toss.TossResult;
import com.shoppinglive.payment.payment.dto.CreatePaymentRequest;
import com.shoppinglive.payment.payment.dto.SellerAmountRequest;
import com.shoppinglive.payment.refund.entity.Refund;
import com.shoppinglive.payment.refund.event.RefundRequestParser;
import com.shoppinglive.payment.refund.repository.RefundRepository;
import com.shoppinglive.payment.refund.service.user.UserRefundExecutor;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 고객 환불 실행을 실제 PostgreSQL과 가짜 토스로 확인한다. 실제 토스는 부르지 않는다. */
@SpringBootTest(
        properties = {"spring.profiles.active=test", "shoppinglive.outbox.relay.enabled=false"})
@Tag("postgres")
@ExtendWith(OutputCaptureExtension.class)
@EnabledIfEnvironmentVariable(named = "PAYMENT_TEST_POSTGRES_URL", matches = ".+")
class UserRefundExecutorPostgresTest extends RefundPostgresTestSupport {
    @Test
    @DisplayName("[LED-06] MOCK_2 환불의 보관금 줄에 결제의 PG를 기록한다")
    void refundLedgerUsesStoredProvider() throws Exception {
        String order = newOrderRef();
        long paymentId = approved(order, true);
        jdbc.update("UPDATE payment SET pg_provider='MOCK_2' WHERE id=?", paymentId);
        Refund refund = receive(order, paymentId, order + "-S1", 4000);
        when(mock2.cancel(any(), any(), any(), any())).thenReturn(canceled(refund));
        executor.execute(refund);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT e.pg_provider FROM ledger_entry e JOIN ledger_journal j ON j.id=e.journal_id WHERE j.ref_type='REFUND_SUCCEEDED' AND j.ref_id=? AND e.account='PG_CUSTODY'",
                                String.class,
                                refund.getId().toString()))
                .isEqualTo("MOCK_2");
        verify(toss, never()).cancel(any(), any(), any(), any());
    }

    @Test
    @DisplayName("[PAY-ROUTE-03] MOCK_2 환불 복구는 조회와 재취소를 원래 PG로 보낸다")
    void recoveryUsesStoredProvider() throws Exception {
        String order = newOrderRef();
        long paymentId = approved(order, true);
        jdbc.update("UPDATE payment SET pg_provider='MOCK_2' WHERE id=?", paymentId);
        Refund refund = receive(order, paymentId, order + "-S1", 4000);
        when(mock2.cancel(any(), any(), any(), any()))
                .thenReturn(new TossResult.Unknown("시간 초과"), canceled(refund));
        when(mock2.getPayment(key(order)))
                .thenReturn(new TossResult.Success(tossPayment(refund, "DONE", false)));
        executor.execute(refund);
        makeDue(refund);
        executor.retryDue();
        verify(mock2).getPayment(key(order));
        verify(mock2, times(2))
                .cancel(key(order), reason(refund), refund.getRefundRequestId(), 4000L);
        verify(toss, never()).getPayment(anyString());
        verify(toss, never()).cancel(any(), any(), any(), any());
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "SUCCEEDED");
    }

    @Test
    @DisplayName("[PAY-ROUTE-03][REF-EXEC-06] PG를 정할 수 없는 고객 환불은 선점하고 보내지 않은 시도로 기록한 뒤 다음 시도로 미룬다")
    void unresolvedProviderIsNotSent(CapturedOutput output) throws Exception {
        String order = newOrderRef();
        long paymentId = approved(order, true);
        Refund refund = receive(order, paymentId, order + "-S1", 4000);

        UnresolvedPg.set(jdbc, paymentId);
        executor.execute(refund);

        Map<String, Object> row = refund(refund.getRefundRequestId());
        assertThat(row).containsEntry("attempt_count", 1).containsEntry("status", "PROCESSING");
        assertThat(row.get("next_attempt_at")).isNotNull();
        assertThat(row.get("check_deadline_at")).isNotNull();
        assertThat(
                        jdbc.queryForList(
                                "SELECT outcome FROM pg_call WHERE payment_id = ? AND kind = 'CANCEL'",
                                String.class,
                                paymentId))
                .containsExactly("NOT_SENT");
        assertNoMoneyMoved(refund, paymentId);
        assertThat(results(order)).isEmpty();
        assertThat(UnresolvedPg.causeLogs(output.getAll(), paymentId)).isPositive();
        verify(toss, never()).cancel(any(), any(), any(), any());
        verifyNoInteractions(mock2);
    }

    @Test
    @DisplayName(
            "[PAY-ROUTE-03][REF-EXEC-06] PG를 정할 수 없는 고객 환불도 상한이 지나면 PG 호출 없이 UNKNOWN으로 멈추고 ERROR를 한 번 남긴다")
    void unresolvedProviderStopsAtDeadline(CapturedOutput output) throws Exception {
        String order = newOrderRef();
        long paymentId = approved(order, true);
        Refund refund = receive(order, paymentId, order + "-S1", 4000);

        UnresolvedPg.set(jdbc, paymentId);
        executor.execute(refund);
        expireDeadline(refund);
        makeDue(refund);
        executor.retryDue();
        executor.retryDue();

        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(refund(refund.getRefundRequestId()).get("next_attempt_at")).isNull();
        assertThat(deadlineLogs(output, refund)).isEqualTo(1);
        assertThat(results(order)).isEmpty();
        assertNoMoneyMoved(refund, paymentId);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM payment WHERE id = ?", String.class, paymentId))
                .isEqualTo("APPROVED");
        verify(toss, never()).cancel(any(), any(), any(), any());
        verify(toss, never()).getPayment(anyString());
        verifyNoInteractions(mock2);
    }

    static final String SCHEMA =
            "payment_user_refund_" + UUID.randomUUID().toString().replace("-", "");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry p) {
        String url = System.getenv("PAYMENT_TEST_POSTGRES_URL");
        p.add(
                "spring.datasource.url",
                () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
        p.add("spring.datasource.username", () -> System.getenv("PAYMENT_TEST_POSTGRES_USER"));
        p.add("spring.datasource.password", () -> System.getenv("PAYMENT_TEST_POSTGRES_PASSWORD"));
        p.add("spring.flyway.schemas", () -> SCHEMA);
        p.add("spring.datasource.hikari.maximum-pool-size", () -> 4);
        p.add("payment.core-service-token", () -> "payment-user-refund-test-credential-32");
        p.add("spring.kafka.bootstrap-servers", () -> "localhost:1");
    }

    @Autowired UserRefundExecutor executor;
    @Autowired DataSource dataSource;

    @MockitoBean TossPaymentsClient toss;

    @MockitoBean(name = "mock2PaymentsClient")
    com.shoppinglive.payment.client.PgClient mock2;

    @MockitoSpyBean RefundRepository refundRepository;

    @Test
    @DisplayName("[PAY-ROUTE-03] MOCK_2 결제 환불은 MOCK_2로만 취소한다")
    void routesRefundToStoredPg() throws Exception {
        String order = "OD-" + UUID.randomUUID().toString().substring(0, 13);
        long id = approved(order, true);
        jdbc.update("UPDATE payment SET pg_provider='MOCK_2' WHERE id=?", id);
        String seller =
                jdbc.queryForObject(
                        "SELECT seller_order_number FROM payment_seller_amount WHERE payment_id=? LIMIT 1",
                        String.class,
                        id);
        Refund refund = receive(order, id, seller, 1000);
        when(toss.cancel(anyString(), anyString(), anyString(), any()))
                .thenReturn(new TossResult.NotSent("test"));
        when(mock2.cancel(anyString(), anyString(), anyString(), any()))
                .thenReturn(new TossResult.NotSent("test"));
        executor.execute(refund);
        verify(mock2).cancel(anyString(), anyString(), anyString(), any());
        verify(toss, never()).cancel(anyString(), anyString(), anyString(), any());
    }

    /** retryDue는 스키마 전체의 due 행을 집으므로 앞 테스트가 남긴 행을 대상에서 뺀다. */
    @BeforeEach
    void clearDueRefunds() {
        jdbc.update(
                "UPDATE refund SET next_attempt_at = NULL WHERE status IN ('PROCESSING', 'UNKNOWN')");
    }

    private String key(String orderRef) {
        return "pk-" + orderRef;
    }

    private long approved(String orderRef, boolean partialCancelable) {
        long id = newPayment(orderRef);
        approve(id, orderRef, partialCancelable);
        return id;
    }

    private void approve(long id, String orderRef, boolean partialCancelable) {
        jdbc.update(
                "UPDATE payment SET status = 'APPROVED', partial_cancelable = ?,"
                        + " pg_payment_key = ? WHERE id = ?",
                partialCancelable,
                key(orderRef),
                id);
    }

    private Refund receive(String orderRef, long paymentId, String seller, long amount)
            throws Exception {
        ObjectNode request = request(orderRef, paymentId, "USER_REFUND");
        request.put("amount", amount);
        ObjectNode item = (ObjectNode) request.get("items").get(0);
        item.put("sellerOrderNumber", seller);
        item.put("amount", amount);
        ((ObjectNode) item.get("orderItems").get(0)).put("amount", amount);
        return intake.receive(copy(request)).orElseThrow();
    }

    private static String reason(Refund refund) {
        return "고객 환불 " + refund.getRefundRequestId();
    }

    private TossResult canceled(Refund refund) {
        return new TossResult.Success(tossPayment(refund, "PARTIAL_CANCELED", true));
    }

    private TossPayment tossPayment(Refund refund, String status, boolean withCancel) {
        return new TossPayment(
                "pk",
                "o",
                status,
                AMOUNT,
                null,
                true,
                withCancel
                        ? List.of(
                                new TossPayment.Cancel(
                                        "tx-" + refund.getId(),
                                        reason(refund),
                                        refund.getAmount(),
                                        "DONE"))
                        : List.of());
    }

    private void makeDue(Refund refund) {
        jdbc.update(
                "UPDATE refund SET next_attempt_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)),
                refund.getId());
    }

    private void assertNoMoneyMoved(Refund refund, long paymentId) {
        assertThat(
                        jdbc.queryForObject(
                                "SELECT refunded_amount FROM payment WHERE id = ?",
                                Long.class,
                                paymentId))
                .isZero();
        assertThat(refund(refund.getRefundRequestId())).containsEntry("refunded_amount", 0L);
    }

    private void assertFailed(Refund refund, String code) {
        assertThat(refund(refund.getRefundRequestId()))
                .containsEntry("status", "FAILED")
                .containsEntry("failure_code", code)
                .containsEntry("result_version", 1);
    }

    @Test
    @DisplayName("[REF-EXEC-02] 부분 환불은 요청 금액과 멱등 키 refund_request_id로 취소하고 성공을 반영한다")
    void partialRefund() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any())).thenReturn(canceled(refund));

        executor.execute(refund);

        verify(toss).cancel(key(orderRef), reason(refund), refund.getRefundRequestId(), 4000L);
        assertThat(refund(refund.getRefundRequestId()))
                .containsEntry("status", "SUCCEEDED")
                .containsEntry("pg_transaction_key", "tx-" + refund.getId());
        assertThat(jdbc.queryForMap("SELECT * FROM payment WHERE id = ?", paymentId))
                .containsEntry("status", "PARTIALLY_REFUNDED")
                .containsEntry("refunded_amount", 4000L);
        assertThat(results(orderRef)).hasSize(1);
    }

    @Test
    @DisplayName("[REF-EXEC-02] 전액 환불은 금액 없이 취소한다. 부분 취소가 안 되는 결제도 전액은 된다")
    void fullRefund() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, false);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", AMOUNT);
        when(toss.cancel(any(), any(), any(), isNull())).thenReturn(canceled(refund));

        executor.execute(refund);

        verify(toss).cancel(key(orderRef), reason(refund), refund.getRefundRequestId(), null);
        assertThat(jdbc.queryForMap("SELECT * FROM payment WHERE id = ?", paymentId))
                .containsEntry("status", "REFUNDED")
                .containsEntry("refunded_amount", AMOUNT);
    }

    @Test
    @DisplayName("[REF-ACCEPT-03] 누적 환불이 결제 금액을 넘으면 토스를 부르지 않고 FAILED(OVER_REFUND)다")
    void overRefund() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund first = receive(orderRef, paymentId, orderRef + "-S1", 20000);
        when(toss.cancel(any(), any(), eq(first.getRefundRequestId()), any()))
                .thenReturn(canceled(first));
        executor.execute(first);
        Refund second = receive(orderRef, paymentId, orderRef + "-S1", 20000);

        executor.execute(second);

        assertFailed(second, "OVER_REFUND");
        verify(toss, never()).cancel(any(), any(), eq(second.getRefundRequestId()), any());
    }

    @Test
    @DisplayName(
            "[REF-EXEC-04][REF-ACCEPT-03] 앞선 환불이 UNKNOWN이어도 뒤 환불의 토스 취소는 나가고, 미확정 금액을 포함한 합계가 결제 금액을 넘으면 FAILED(OVER_REFUND)다")
    void refundAfterUnknownSendsCancelAndCountsUnknownAmount() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund first = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        Refund second = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        Refund third = receive(orderRef, paymentId, orderRef + "-S1", AMOUNT - 8000 + 1);
        when(toss.cancel(any(), any(), eq(first.getRefundRequestId()), any()))
                .thenReturn(new TossResult.Unknown("HTTP 400 ALREADY_REFUNDING_PAYMENT", 400));
        when(toss.cancel(any(), any(), eq(second.getRefundRequestId()), any()))
                .thenReturn(canceled(second));

        executor.execute(first);
        assertThat(refund(first.getRefundRequestId())).containsEntry("status", "UNKNOWN");

        executor.execute(second);

        verify(toss).cancel(key(orderRef), reason(second), second.getRefundRequestId(), 4000L);
        assertThat(refund(second.getRefundRequestId())).containsEntry("status", "SUCCEEDED");

        executor.execute(third);

        assertFailed(third, "OVER_REFUND");
        verify(toss, never()).cancel(any(), any(), eq(third.getRefundRequestId()), any());
    }

    @Test
    @DisplayName("[REF-ACCEPT-03] 합이 결제 금액을 넘는 동시 요청은 한 건만 토스로 간다")
    void concurrentOverRefund() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund a = receive(orderRef, paymentId, orderRef + "-S1", 20000);
        Refund b = receive(orderRef, paymentId, orderRef + "-S1", 20000);
        when(toss.cancel(any(), any(), anyString(), any()))
                .thenAnswer(
                        call ->
                                canceled(
                                        call.getArgument(2).equals(a.getRefundRequestId())
                                                ? a
                                                : b));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            for (Refund refund : List.of(a, b)) {
                pool.submit(
                        () -> {
                            start.await();
                            executor.execute(refund);
                            return null;
                        });
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        verify(toss, times(1)).cancel(any(), any(), any(), any());
        assertThat(
                        List.of(
                                refund(a.getRefundRequestId()).get("status"),
                                refund(b.getRefundRequestId()).get("status")))
                .containsExactlyInAnyOrder("SUCCEEDED", "FAILED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT refunded_amount FROM payment WHERE id = ?",
                                Long.class,
                                paymentId))
                .isEqualTo(20000L);
    }

    @Test
    @DisplayName("[REF-ACCEPT-03] 판매자 주문별 누적 환불이 그 주문 금액을 넘어도 OVER_REFUND다")
    void sellerOverRefund() throws Exception {
        String orderRef = newOrderRef();
        payments.create(
                new CreatePaymentRequest(
                        orderRef,
                        UUID.fromString(BUYER),
                        AMOUNT,
                        OffsetDateTime.now().plusMinutes(10),
                        List.of(
                                new SellerAmountRequest(
                                        orderRef + "-S1",
                                        UUID.randomUUID(),
                                        10000L,
                                        new BigDecimal("0.1000")),
                                new SellerAmountRequest(
                                        orderRef + "-S2",
                                        UUID.randomUUID(),
                                        20000L,
                                        new BigDecimal("0.1000")))));
        long paymentId =
                jdbc.queryForObject(
                        "SELECT id FROM payment WHERE order_ref = ?", Long.class, orderRef);
        approve(paymentId, orderRef, true);
        Refund first = receive(orderRef, paymentId, orderRef + "-S1", 8000);
        when(toss.cancel(any(), any(), eq(first.getRefundRequestId()), any()))
                .thenReturn(canceled(first));
        executor.execute(first);
        Refund second = receive(orderRef, paymentId, orderRef + "-S1", 8000);

        executor.execute(second);

        assertFailed(second, "OVER_REFUND");
    }

    @Test
    @DisplayName("[REF-ACCEPT-03] 판매자 한도는 품목 7,000원과 배송비 3,000원이고 합이 한도를 넘는 환불은 OVER_REFUND다")
    void sellerLimitIncludesShippingFee() throws Exception {
        String orderRef = newOrderRef();
        payments.create(
                new CreatePaymentRequest(
                        orderRef,
                        UUID.fromString(BUYER),
                        AMOUNT,
                        OffsetDateTime.now().plusMinutes(10),
                        List.of(
                                new SellerAmountRequest(
                                        orderRef + "-S1",
                                        UUID.randomUUID(),
                                        10000L,
                                        new BigDecimal("0.1000")),
                                new SellerAmountRequest(
                                        orderRef + "-S2",
                                        UUID.randomUUID(),
                                        20000L,
                                        new BigDecimal("0.1000")))));
        long paymentId =
                jdbc.queryForObject(
                        "SELECT id FROM payment WHERE order_ref = ?", Long.class, orderRef);
        approve(paymentId, orderRef, true);
        Refund item = receive(orderRef, paymentId, orderRef + "-S1", 7000);
        when(toss.cancel(any(), any(), eq(item.getRefundRequestId()), any()))
                .thenReturn(canceled(item));
        executor.execute(item);
        Refund shipping = receive(orderRef, paymentId, orderRef + "-S1", 3000);
        when(toss.cancel(any(), any(), eq(shipping.getRefundRequestId()), any()))
                .thenReturn(canceled(shipping));
        executor.execute(shipping);
        Refund over = receive(orderRef, paymentId, orderRef + "-S1", 1);

        executor.execute(over);

        assertThat(refund(item.getRefundRequestId())).containsEntry("status", "SUCCEEDED");
        assertThat(refund(shipping.getRefundRequestId())).containsEntry("status", "SUCCEEDED");
        assertFailed(over, "OVER_REFUND");
    }

    @Test
    @DisplayName("[REF-ACCEPT-04] 부분 취소 불가·없는 판매자 주문·환불 불가 상태는 돈을 움직이지 않고 FAILED다")
    void rejectsBeforeToss() throws Exception {
        String partialRef = newOrderRef();
        long partialPayment = approved(partialRef, false);
        Refund partial = receive(partialRef, partialPayment, partialRef + "-S1", 4000);
        executor.execute(partial);
        assertFailed(partial, "PARTIAL_NOT_ALLOWED");
        assertNoMoneyMoved(partial, partialPayment);

        String sellerRef = newOrderRef();
        long sellerPayment = approved(sellerRef, true);
        Refund seller = receive(sellerRef, sellerPayment, "other-seller-order", 4000);
        executor.execute(seller);
        assertFailed(seller, "UNKNOWN_SELLER_ORDER");
        assertNoMoneyMoved(seller, sellerPayment);

        String createdRef = newOrderRef();
        long createdPayment = newPayment(createdRef);
        Refund created = receive(createdRef, createdPayment, createdRef + "-S1", 4000);
        executor.execute(created);
        assertFailed(created, "NOT_REFUNDABLE");
        assertNoMoneyMoved(created, createdPayment);

        verify(toss, never()).cancel(any(), any(), any(), any());
    }

    @Test
    @DisplayName("[REF-ACCEPT-04] 항목 합이 금액과 다른 요청은 토스를 부르지 않고 FAILED(NOT_REFUNDABLE)다")
    void rejectsItemSumMismatch() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        ObjectNode request = request(orderRef, paymentId, "USER_REFUND");
        ((ObjectNode) request.get("items").get(0)).put("amount", 3000);
        Refund mismatch = intake.receive(copy(request)).orElseThrow();

        executor.execute(mismatch);

        assertFailed(mismatch, "NOT_REFUNDABLE");
        verify(toss, never()).cancel(any(), any(), any(), any());
    }

    @Test
    @DisplayName("[REF-EXEC-05] 전체 0원 환불은 토스·분개·결제 변경 없이 SUCCEEDED(0)이고, 결제에 없는 0원 판매자 줄도 통과한다")
    void zeroRefundSucceedsWithoutMovingMoney() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, false);
        Refund refund = receive(orderRef, paymentId, "free-seller-order", 0);

        executor.execute(refund);

        assertThat(refund(refund.getRefundRequestId()))
                .containsEntry("status", "SUCCEEDED")
                .containsEntry("refunded_amount", 0L)
                .containsEntry("pg_transaction_key", null)
                .containsEntry("result_version", 1);
        assertThat(jdbc.queryForMap("SELECT * FROM payment WHERE id = ?", paymentId))
                .containsEntry("status", "APPROVED")
                .containsEntry("refunded_amount", 0L);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM ledger_journal WHERE ref_type = 'REFUND_SUCCEEDED'"
                                        + " AND ref_id = ?",
                                Integer.class,
                                String.valueOf(refund.getId())))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM refund_item WHERE refund_id = ?",
                                Integer.class,
                                refund.getId()))
                .isZero();
        assertThat(results(orderRef).get(0).get("payload").get("status").asText())
                .isEqualTo("SUCCEEDED");
        verify(toss, never()).cancel(any(), any(), any(), any());
    }

    @Test
    @DisplayName("[REF-EXEC-05] 0원 환불도 환불할 수 없는 결제 상태면 FAILED(NOT_REFUNDABLE)다")
    void zeroRefundStillChecksPaymentStatus() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = newPayment(orderRef);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 0);

        executor.execute(refund);

        assertFailed(refund, "NOT_REFUNDABLE");
    }

    @Test
    @DisplayName(
            "[REF-EXEC-05] 이미 REFUNDED인 결제의 0원 환불은 SUCCEEDED(0)이고, 금액이 있는 환불과 CANCELED 결제는 FAILED다")
    void zeroRefundAfterFullRefund() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        jdbc.update(
                "UPDATE payment SET status = 'REFUNDED', refunded_amount = ? WHERE id = ?",
                AMOUNT,
                paymentId);

        Refund zero = receive(orderRef, paymentId, orderRef + "-S1", 0);
        executor.execute(zero);
        assertThat(refund(zero.getRefundRequestId()))
                .containsEntry("status", "SUCCEEDED")
                .containsEntry("refunded_amount", 0L)
                .containsEntry("pg_transaction_key", null);
        assertThat(jdbc.queryForMap("SELECT * FROM payment WHERE id = ?", paymentId))
                .containsEntry("status", "REFUNDED")
                .containsEntry("refunded_amount", AMOUNT);

        Refund paid = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        executor.execute(paid);
        assertFailed(paid, "NOT_REFUNDABLE");

        String canceledRef = newOrderRef();
        long canceledPayment = approved(canceledRef, true);
        jdbc.update("UPDATE payment SET status = 'CANCELED' WHERE id = ?", canceledPayment);
        Refund canceled = receive(canceledRef, canceledPayment, canceledRef + "-S1", 0);
        executor.execute(canceled);
        assertFailed(canceled, "NOT_REFUNDABLE");

        verify(toss, never()).cancel(any(), any(), any(), any());
    }

    @Test
    @DisplayName("[REF-EXEC-05] 금액이 있는 요청의 0원 판매자 줄은 검증과 refund_item에서 빠지고 나머지만 환불한다")
    void mixedZeroSellerLine() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        ObjectNode request = request(orderRef, paymentId, "USER_REFUND");
        ObjectNode free = ((ObjectNode) request.get("items").get(0)).deepCopy();
        free.put("sellerOrderNumber", "free-seller-order");
        free.put("amount", 0);
        ((ObjectNode) free.get("orderItems").get(0)).put("amount", 0);
        ((com.fasterxml.jackson.databind.node.ArrayNode) request.get("items")).add(free);
        Refund refund = intake.receive(copy(request)).orElseThrow();
        when(toss.cancel(any(), any(), any(), any())).thenReturn(canceled(refund));

        executor.execute(refund);

        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "SUCCEEDED");
        assertThat(
                        jdbc.queryForList(
                                "SELECT seller_order_number FROM refund_item WHERE refund_id = ?",
                                String.class,
                                refund.getId()))
                .containsExactly(orderRef + "-S1");
    }

    @Test
    @DisplayName("[REF-EXEC-02] 판매자 ID로 온 환불은 주문번호로 결제를 찾아 반영하고 결과에 paymentId를 넣지 않는다")
    void sellerIdRefund() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = sellerIdPayment(orderRef);
        Refund refund = receiveBySellerId(orderRef, SELLER, 8000);
        when(toss.cancel(any(), any(), any(), any())).thenReturn(canceled(refund));

        executor.execute(refund);

        assertThat(refund(refund.getRefundRequestId()))
                .containsEntry("payment_id", paymentId)
                .containsEntry("status", "SUCCEEDED");
        Map<String, Object> item =
                jdbc.queryForMap("SELECT * FROM refund_item WHERE refund_id = ?", refund.getId());
        assertThat(item).containsEntry("seller_id", SELLER).containsEntry("amount", 8000L);
        assertThat(item.get("seller_order_number")).isNull();
        assertThat(results(orderRef)).hasSize(1);
        assertThat(results(orderRef).get(0).get("payload").has("paymentId")).isFalse();

        // 전체 한도는 남았지만 이 판매자의 한도는 모두 썼다
        Refund over = receiveBySellerId(orderRef, SELLER, 1);
        executor.execute(over);
        assertFailed(over, "OVER_REFUND");

        Refund unknownSeller =
                receiveBySellerId(orderRef, "99999999-9999-4999-8999-999999999999", 1);
        executor.execute(unknownSeller);
        assertFailed(unknownSeller, "UNKNOWN_SELLER_ORDER");
    }

    @Test
    @DisplayName("[REF-ACCEPT-03] 판매자 주문 번호로 환불한 금액과 판매자 ID로 온 환불을 같은 판매자 한도로 계산한다")
    void mixedFormatsShareSellerLimit() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        // 전체 한도에 먼저 걸리지 않도록 다른 판매자 금액을 둔다
        jdbc.update(
                "UPDATE payment_seller_amount SET seller_id = ?, amount = 8000 WHERE payment_id = ?",
                SELLER,
                paymentId);
        Refund old = receive(orderRef, paymentId, orderRef + "-S1", 3000);
        when(toss.cancel(any(), any(), any(), any())).thenReturn(canceled(old));
        executor.execute(old);
        assertThat(
                        jdbc.queryForMap(
                                "SELECT seller_id, seller_order_number FROM refund_item WHERE refund_id = ?",
                                old.getId()))
                .containsEntry("seller_id", SELLER)
                .containsEntry("seller_order_number", orderRef + "-S1");

        Refund over = receiveBySellerId(orderRef, SELLER, 6000);
        executor.execute(over);
        assertFailed(over, "OVER_REFUND");

        Refund rest = receiveBySellerId(orderRef, SELLER, 5000);
        when(toss.cancel(any(), any(), any(), any())).thenReturn(canceled(rest));
        executor.execute(rest);
        assertThat(refund(rest.getRefundRequestId())).containsEntry("status", "SUCCEEDED");
    }

    @Test
    @DisplayName("[REF-EXEC-05] 결제 금액이 없는 0원 판매자만 판매자 ID로 환불해도 토스 호출 없이 성공한다")
    void sellerIdZeroRefund() throws Exception {
        String orderRef = newOrderRef();
        sellerIdPayment(orderRef);
        Refund refund = receiveBySellerId(orderRef, "99999999-9999-4999-8999-999999999999", 0);

        executor.execute(refund);

        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "SUCCEEDED");
        verify(toss, never()).cancel(any(), any(), any(), any());
    }

    private static final String SELLER = "33333333-3333-4333-8333-333333333333";

    /** 새 Core처럼 판매자 주문 번호와 수수료율 없이 판매자 2명의 결제(8000 + 5000)를 만들어 승인 상태로 둔다. */
    private long sellerIdPayment(String orderRef) {
        payments.create(
                new CreatePaymentRequest(
                        orderRef,
                        UUID.fromString(BUYER),
                        13000L,
                        OffsetDateTime.now().plusMinutes(10),
                        List.of(
                                new SellerAmountRequest(null, UUID.fromString(SELLER), 8000L, null),
                                new SellerAmountRequest(null, UUID.randomUUID(), 5000L, null))));
        long id =
                jdbc.queryForObject(
                        "SELECT id FROM payment WHERE order_ref = ?", Long.class, orderRef);
        approve(id, orderRef, true);
        return id;
    }

    /** 새 Core가 보내는 모양의 요청이다. 실제 수신처럼 파서를 거친다. */
    private Refund receiveBySellerId(String orderRef, String sellerId, long amount)
            throws Exception {
        String event =
                """
                {"eventId":"%s","eventType":"RefundRequested","schemaVersion":1,
                 "source":"commercecore-service","aggregateId":"%s",
                 "occurredAt":"2026-12-20T06:00:00Z",
                 "payload":{"refundRequestId":"refund-%s-%d","orderRef":"%s",
                  "purpose":"USER_REFUND","reason":"CUSTOMER_REQUEST","currency":"KRW",
                  "amount":%d,"items":[{"sellerId":"%s","amount":%d}],
                  "requestedAt":"2026-12-20T06:00:00Z"}}
                """
                        .formatted(
                                UUID.randomUUID(),
                                orderRef,
                                orderRef,
                                System.nanoTime(),
                                orderRef,
                                amount,
                                sellerId,
                                amount);
        return intake.receive(RefundRequestParser.parse(orderRef, event)).orElseThrow();
    }

    @Test
    @DisplayName("[REF-EXEC-03] 토스가 거절하면 FAILED와 환불액 0 결과를 남긴다")
    void declined() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any()))
                .thenReturn(new TossResult.Declined("NOT_CANCELABLE_AMOUNT", "거절", 400));

        executor.execute(refund);

        assertFailed(refund, "NOT_CANCELABLE_AMOUNT");
        assertNoMoneyMoved(refund, paymentId);
        assertThat(results(orderRef).get(0).get("payload").get("refundedAmount").longValue())
                .isZero();
    }

    @Test
    @DisplayName("[REF-EXEC-04] 결과 불명은 UNKNOWN으로 두고 결과를 보내지 않는다. 조회에 취소가 있으면 재요청 없이 성공 반영한다")
    void unknownThenFoundByQuery() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any())).thenReturn(new TossResult.Unknown("시간 초과"));

        executor.execute(refund);

        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(refund(refund.getRefundRequestId()).get("check_deadline_at")).isNotNull();
        assertThat(results(orderRef)).isEmpty();

        when(toss.getPayment(key(orderRef))).thenReturn(canceled(refund));
        makeDue(refund);
        executor.retryDue();

        verify(toss, times(1)).cancel(any(), any(), any(), any());
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "SUCCEEDED");
        assertThat(results(orderRef)).hasSize(1);
    }

    @Test
    @DisplayName("[REF-EXEC-04] 조회에 취소 내역이 없으면 같은 멱등 키·본문으로 다시 요청한다")
    void unknownThenResendsSameKey() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any()))
                .thenReturn(new TossResult.Unknown("시간 초과"), canceled(refund));
        when(toss.getPayment(key(orderRef)))
                .thenReturn(new TossResult.Success(tossPayment(refund, "DONE", false)));

        executor.execute(refund);
        makeDue(refund);
        executor.retryDue();

        verify(toss, times(2))
                .cancel(key(orderRef), reason(refund), refund.getRefundRequestId(), 4000L);
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "SUCCEEDED");
    }

    @Test
    @DisplayName("[REF-EXEC-04] 결과 불명 뒤 재요청이 거절돼도 앞선 취소가 성공했을 수 있어 FAILED로 단정하지 않는다")
    void declinedAfterUnknownStaysUnknown() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any()))
                .thenReturn(
                        new TossResult.Unknown("시간 초과"),
                        new TossResult.Declined("ALREADY_CANCELED_PAYMENT", "이미 취소", 400));
        when(toss.getPayment(key(orderRef)))
                .thenReturn(new TossResult.Success(tossPayment(refund, "DONE", false)));

        executor.execute(refund);
        makeDue(refund);
        executor.retryDue();

        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(results(orderRef)).isEmpty();
    }

    @Test
    @DisplayName("[REF-EXEC-04] 조회 마감이 지나면 재요청 없이 멈추고 UNKNOWN을 유지한다")
    void stopsAfterDeadline() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any())).thenReturn(new TossResult.Unknown("시간 초과"));
        when(toss.getPayment(key(orderRef)))
                .thenReturn(new TossResult.Success(tossPayment(refund, "DONE", false)));
        executor.execute(refund);
        jdbc.update(
                "UPDATE refund SET check_deadline_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)),
                refund.getId());
        makeDue(refund);

        executor.retryDue();

        verify(toss, times(1)).cancel(any(), any(), any(), any());
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(refund(refund.getRefundRequestId()).get("next_attempt_at")).isNull();
        assertThat(results(orderRef)).isEmpty();
    }

    @Test
    @DisplayName("[REF-EXEC-04] 토스 취소는 확인됐는데 결제 반영이 계속 실패해도 조회 마감이 지나면 멈춘다")
    void stopsAtDeadlineWhenSettleKeepsFailing() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any())).thenReturn(new TossResult.Unknown("시간 초과"));
        when(toss.getPayment(key(orderRef))).thenReturn(canceled(refund));
        executor.execute(refund);
        jdbc.update("UPDATE payment SET refunded_amount = ? WHERE id = ?", AMOUNT - 1, paymentId);
        jdbc.update(
                "UPDATE refund SET check_deadline_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)),
                refund.getId());
        makeDue(refund);

        executor.retryDue();

        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(refund(refund.getRefundRequestId()).get("next_attempt_at")).isNull();
        assertThat(results(orderRef)).isEmpty();
    }

    @Test
    @DisplayName("[REF-EXEC-01] 커밋 뒤 실행되지 못한 환불은 재처리가 집고, 선점된 환불은 다시 실행하지 않으며, 시스템 보상은 집지 않는다")
    void retriesOnlyDueUserRefunds() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        String otherRef = newOrderRef();
        Refund compensation =
                intake.receive(request(otherRef, approved(otherRef, true), "SYSTEM_COMPENSATION"))
                        .orElseThrow();
        makeDue(refund);
        makeDue(compensation);
        when(toss.cancel(any(), any(), any(), any())).thenReturn(canceled(refund));

        executor.retryDue();
        executor.execute(refund);

        verify(toss, times(1)).cancel(any(), any(), any(), any());
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "SUCCEEDED");
        assertThat(refund(compensation.getRefundRequestId()))
                .containsEntry("status", "PROCESSING")
                .containsEntry("attempt_count", 0);
    }

    @Test
    @DisplayName("[REF-EXEC-01] 첫 호출이 토스에 가지 않았으면 PROCESSING으로 돌려 다음 실행이 다시 검증한다")
    void notSentReturnsToProcessing() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any()))
                .thenReturn(new TossResult.NotSent("연결 실패"), canceled(refund));

        executor.execute(refund);

        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "PROCESSING");
        assertThat(refund(refund.getRefundRequestId()).get("check_deadline_at")).isNotNull();

        makeDue(refund);
        executor.retryDue();

        verify(toss, never()).getPayment(any());
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "SUCCEEDED");
    }

    @Test
    @DisplayName("[REF-EXEC-04] 선점이 지난 뒤 늦게 온 NotSent는 다른 실행이 잡은 UNKNOWN 예약을 풀지 않는다")
    void lateNotSentKeepsNewerReservation() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.getPayment(key(orderRef)))
                .thenReturn(new TossResult.Success(tossPayment(refund, "DONE", false)));
        AtomicInteger calls = new AtomicInteger();
        when(toss.cancel(any(), any(), any(), any()))
                .thenAnswer(
                        call -> {
                            if (calls.incrementAndGet() == 2) {
                                return new TossResult.Unknown("시간 초과");
                            }
                            // 첫 실행이 선점 시간을 넘겨 멈춘 사이 재처리가 같은 환불을 다시 요청한다
                            makeDue(refund);
                            executor.retryDue();
                            return new TossResult.NotSent("연결 실패");
                        });

        executor.execute(refund);

        assertThat(calls).hasValue(2);
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(refund(refund.getRefundRequestId()).get("check_deadline_at")).isNotNull();
    }

    @Test
    @DisplayName("[REF-EXEC-06] NOT_SENT 뒤 결과 불명 호출이 있으면 마감에도 UNKNOWN으로 멈추고 한도를 잡으며 ERROR는 한 번이다")
    void unknownCallStaysUnknownAtDeadline(CapturedOutput output) throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 20000);
        when(toss.cancel(any(), any(), eq(refund.getRefundRequestId()), any()))
                .thenReturn(new TossResult.NotSent("연결 실패"), new TossResult.Unknown("시간 초과"));
        when(toss.getPayment(key(orderRef)))
                .thenReturn(new TossResult.Success(tossPayment(refund, "DONE", false)));
        executor.execute(refund);
        makeDue(refund);
        executor.retryDue();
        expireDeadline(refund);
        makeDue(refund);

        executor.retryDue();
        executor.retryDue();

        verify(toss, times(2)).cancel(any(), any(), eq(refund.getRefundRequestId()), any());
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(refund(refund.getRefundRequestId()).get("next_attempt_at")).isNull();
        assertThat(results(orderRef)).isEmpty();
        assertThat(deadlineLogs(output, refund)).isEqualTo(1);

        Refund other = receive(orderRef, paymentId, orderRef + "-S1", 20000);
        executor.execute(other);
        assertFailed(other, "OVER_REFUND");
    }

    @Test
    @DisplayName("[REF-EXEC-06] 조회 중 다른 실행이 선점하면 멈춘 실행은 취소를 다시 보내지 않는다")
    void staleRecoveryDoesNotResend() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any())).thenReturn(new TossResult.Unknown("시간 초과"));
        when(toss.getPayment(key(orderRef)))
                .thenAnswer(
                        call -> {
                            jdbc.update(
                                    "UPDATE refund SET attempt_count = attempt_count + 1 WHERE id = ?",
                                    refund.getId());
                            return new TossResult.Success(tossPayment(refund, "DONE", false));
                        });
        executor.execute(refund);
        makeDue(refund);

        executor.retryDue();

        verify(toss, times(1)).cancel(any(), any(), any(), any());
    }

    @Test
    @DisplayName("[REF-EXEC-06] 429 취소 뒤 마감 조회도 429면 FAILED가 아니고 결과 없이 한도를 잡으며 같은 키만 쓴다")
    void http429StaysUnknownThroughDeadline(CapturedOutput output) throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 20000);
        when(toss.cancel(any(), any(), any(), any()))
                .thenReturn(new TossResult.NotSent("HTTP 429", 429));
        when(toss.getPayment(key(orderRef))).thenReturn(new TossResult.NotSent("HTTP 429", 429));

        executor.execute(refund);
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        expireDeadline(refund);
        makeDue(refund);
        executor.retryDue();
        executor.retryDue();

        verify(toss, times(1))
                .cancel(key(orderRef), reason(refund), refund.getRefundRequestId(), 20000L);
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(refund(refund.getRefundRequestId()).get("next_attempt_at")).isNull();
        assertThat(results(orderRef)).isEmpty();
        assertThat(deadlineLogs(output, refund)).isEqualTo(1);

        Refund other = receive(orderRef, paymentId, orderRef + "-S1", 20000);
        executor.execute(other);
        assertFailed(other, "OVER_REFUND");
    }

    @Test
    @DisplayName("[REF-EXEC-06] 429 뒤 조회에서 취소 내역을 찾으면 재요청 없이 SUCCEEDED다")
    void http429ThenCancelFound() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any()))
                .thenReturn(new TossResult.NotSent("HTTP 429", 429));
        when(toss.getPayment(key(orderRef))).thenReturn(canceled(refund));

        executor.execute(refund);
        makeDue(refund);
        executor.retryDue();

        verify(toss, times(1)).cancel(any(), any(), any(), any());
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "SUCCEEDED");
    }

    @Test
    @DisplayName("[REF-EXEC-06] 첫 시도부터 30분까지는 기존 주기, 그 뒤에는 10분 간격으로 재시도한다")
    void retriesEveryTenMinutesAfterThirtyMinutes() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any())).thenReturn(new TossResult.Unknown("시간 초과"));
        when(toss.getPayment(key(orderRef)))
                .thenReturn(new TossResult.Success(tossPayment(refund, "DONE", false)));
        executor.execute(refund);

        makeDue(refund);
        executor.retryDue();
        assertThat(secondsUntilNextAttempt(refund)).isBetween(120L, 181L);

        jdbc.update(
                "UPDATE refund SET check_deadline_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().plus(Duration.ofHours(23))),
                refund.getId());
        makeDue(refund);
        executor.retryDue();
        assertThat(secondsUntilNextAttempt(refund)).isBetween(540L, 601L);
    }

    @Test
    @DisplayName("[REF-EXEC-06] 24시간 상한은 NotSent 뒤 결과 불명으로 밀리지 않고, 지나면 멈추며 ERROR는 한 번이다")
    void stopsAtTwentyFourHoursWithoutExtension(CapturedOutput output) throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any()))
                .thenReturn(new TossResult.NotSent("연결 실패"), new TossResult.Unknown("시간 초과"));
        when(toss.getPayment(key(orderRef)))
                .thenReturn(new TossResult.Success(tossPayment(refund, "DONE", false)));
        executor.execute(refund);
        Instant now = Instant.now();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT check_deadline_at BETWEEN ? AND ? FROM refund WHERE id = ?",
                                Boolean.class,
                                Timestamp.from(now.plus(Duration.ofMinutes(23 * 60 + 59))),
                                Timestamp.from(now.plus(Duration.ofHours(24))),
                                refund.getId()))
                .isTrue();
        jdbc.update(
                "UPDATE refund SET check_deadline_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().plus(Duration.ofHours(1))),
                refund.getId());
        Object deadline = refund(refund.getRefundRequestId()).get("check_deadline_at");
        makeDue(refund);
        executor.retryDue();
        assertThat(refund(refund.getRefundRequestId()).get("check_deadline_at"))
                .isEqualTo(deadline);

        expireDeadline(refund);
        makeDue(refund);
        executor.retryDue();
        executor.retryDue();

        verify(toss, times(2)).cancel(any(), any(), any(), any());
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(refund(refund.getRefundRequestId()).get("next_attempt_at")).isNull();
        assertThat(results(orderRef)).isEmpty();
        assertThat(deadlineLogs(output, refund)).isEqualTo(1);
    }

    @Test
    @DisplayName("[REF-EXEC-06] 연결 실패만 이어져도 FAILED가 아니고 상한에서 UNKNOWN으로 멈춰 한도를 잡는다")
    void connectionFailuresNeverFail(CapturedOutput output) throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 20000);
        when(toss.cancel(any(), any(), eq(refund.getRefundRequestId()), any()))
                .thenReturn(new TossResult.NotSent("연결 실패"));
        when(toss.getPayment(key(orderRef))).thenReturn(new TossResult.NotSent("연결 실패"));

        executor.execute(refund);
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "PROCESSING");
        makeDue(refund);
        executor.retryDue();
        expireDeadline(refund);
        makeDue(refund);
        executor.retryDue();

        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(refund(refund.getRefundRequestId()).get("next_attempt_at")).isNull();
        assertThat(results(orderRef)).isEmpty();
        assertThat(deadlineLogs(output, refund)).isEqualTo(1);

        Refund other = receive(orderRef, paymentId, orderRef + "-S1", 20000);
        executor.execute(other);
        assertFailed(other, "OVER_REFUND");
    }

    @Test
    @DisplayName("[REF-EXEC-06] 이전 호출이 있으면 PROCESSING에서 받은 거절도 FAILED로 끝내지 않는다")
    void declinedAfterEarlierCallIsNotFailed() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any()))
                .thenReturn(
                        new TossResult.NotSent("연결 실패"),
                        new TossResult.Declined("NOT_CANCELABLE_AMOUNT", "거절", 400));

        executor.execute(refund);
        makeDue(refund);
        executor.retryDue();

        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(results(orderRef)).isEmpty();
    }

    @Test
    @DisplayName(
            "[REF-EXEC-01][REF-ACCEPT-03] 잠금을 기다리다 선점을 잃은 실행은 예약·호출하지 않고, 새 실행의 호출 중 한도도 풀리지 않는다")
    void staleExecutionCannotReserve() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = twoSellerPayment(orderRef);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 8000);
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch second = new CountDownLatch(1);
        when(toss.cancel(any(), any(), eq(refund.getRefundRequestId()), any()))
                .thenAnswer(
                        call -> {
                            if (calls.incrementAndGet() == 1) {
                                second.await(1, TimeUnit.SECONDS);
                                return new TossResult.Unknown("시간 초과");
                            }
                            second.countDown();
                            return new TossResult.NotSent("연결 실패");
                        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection lock = lockPayment(paymentId)) {
            Future<?> stale = pool.submit(() -> executor.execute(refund));
            awaitLockWaiters(1);
            makeDue(refund);
            Future<?> newer = pool.submit(() -> executor.retryDue());
            awaitLockWaiters(2);
            lock.rollback();
            stale.get(20, TimeUnit.SECONDS);
            newer.get(20, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(calls).hasValue(1);
        assertThat(cancelCalls(refund)).isEqualTo(1);
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        Refund other = receive(orderRef, paymentId, orderRef + "-S1", 8000);
        executor.execute(other);
        assertFailed(other, "OVER_REFUND");
        verify(toss, never()).cancel(any(), any(), eq(other.getRefundRequestId()), any());
    }

    @Test
    @DisplayName("[REF-EXEC-06] 24시간 상한으로 멈춘 뒤 잠금을 기다리던 실행은 취소를 보내지 않는다")
    void staleExecutionCannotSendAfterStop(CapturedOutput output) throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any())).thenReturn(new TossResult.NotSent("연결 실패"));
        when(toss.getPayment(key(orderRef))).thenReturn(new TossResult.NotSent("연결 실패"));
        executor.execute(refund);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection lock = lockPayment(paymentId)) {
            makeDue(refund);
            Future<?> stale = pool.submit(() -> executor.retryDue());
            awaitLockWaiters(1);
            expireDeadline(refund);
            makeDue(refund);
            executor.retryDue();
            lock.rollback();
            stale.get(20, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        verify(toss, times(1)).cancel(any(), any(), any(), any());
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(refund(refund.getRefundRequestId()).get("next_attempt_at")).isNull();
        assertThat(results(orderRef)).isEmpty();
        assertThat(deadlineLogs(output, refund)).isEqualTo(1);
    }

    @Test
    @DisplayName("[REF-EXEC-06] 상한 뒤 반영이 DB 예외로 실패해도 재전송 없이 멈추고 마감 ERROR는 한 번이다")
    void settleDatabaseFailureStopsAtDeadline(CapturedOutput output) throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        String otherRef = newOrderRef();
        Refund holder = receive(otherRef, approved(otherRef, true), otherRef + "-S1", 4000);
        jdbc.update(
                "UPDATE refund SET pg_transaction_key = ?, next_attempt_at = NULL WHERE id = ?",
                "tx-" + refund.getId(),
                holder.getId());
        when(toss.cancel(any(), any(), any(), any())).thenReturn(new TossResult.Unknown("시간 초과"));
        when(toss.getPayment(key(orderRef))).thenReturn(canceled(refund));
        executor.execute(refund);
        expireDeadline(refund);
        makeDue(refund);

        executor.retryDue();
        executor.retryDue();

        verify(toss, times(1)).cancel(any(), any(), eq(refund.getRefundRequestId()), any());
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(refund(refund.getRefundRequestId()).get("next_attempt_at")).isNull();
        assertThat(results(orderRef)).isEmpty();
        assertThat(deadlineLogs(output, refund)).isEqualTo(1);
    }

    @Test
    @DisplayName("[REF-EXEC-06] 다음 처리 시각은 24시간 상한을 넘지 않는다")
    void nextAttemptIsCappedAtDeadline() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any())).thenReturn(new TossResult.Unknown("시간 초과"));
        when(toss.getPayment(key(orderRef)))
                .thenReturn(new TossResult.Success(tossPayment(refund, "DONE", false)));
        executor.execute(refund);
        jdbc.update(
                "UPDATE refund SET check_deadline_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().plus(Duration.ofMinutes(2))),
                refund.getId());
        makeDue(refund);

        executor.retryDue();

        assertThat(
                        jdbc.queryForObject(
                                "SELECT next_attempt_at <= check_deadline_at FROM refund WHERE id = ?",
                                Boolean.class,
                                refund.getId()))
                .isTrue();
    }

    @Test
    @DisplayName("[REF-EXEC-04] 조회 실패는 취소 없음이 아니므로 마감 전에도 재요청하지 않는다")
    void queryFailureIsNotNoCancel() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);
        when(toss.cancel(any(), any(), any(), any())).thenReturn(new TossResult.Unknown("시간 초과"));
        when(toss.getPayment(key(orderRef)))
                .thenReturn(
                        new TossResult.Unknown("시간 초과"),
                        new TossResult.NotSent("HTTP 429", 429),
                        new TossResult.Declined("NOT_FOUND_PAYMENT", "없음", 404));
        executor.execute(refund);

        for (int i = 0; i < 3; i++) {
            makeDue(refund);
            executor.retryDue();
        }

        verify(toss, times(3)).getPayment(key(orderRef));
        verify(toss, times(1)).cancel(any(), any(), any(), any());
        assertThat(refund(refund.getRefundRequestId())).containsEntry("status", "UNKNOWN");
        assertThat(results(orderRef)).isEmpty();
    }

    @Test
    @DisplayName("[REF-EXEC-01][REF-ACCEPT-03] claim 직후 멈춘 실행은 다음 실행의 선점 번호를 자기 것으로 읽어 취소를 보내지 않는다")
    void stalledAfterClaimCannotAdoptNewerAttempt() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = twoSellerPayment(orderRef);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 8000);
        CountDownLatch claimed = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        CountDownLatch staleCalled = new CountDownLatch(1);
        CountDownLatch newerDone = new CountDownLatch(1);
        AtomicInteger reads = new AtomicInteger();
        AtomicInteger calls = new AtomicInteger();
        // claim은 트랜잭션 안에서 행을 잠그므로 커밋 뒤인 다시 읽기(이 실행의 두 번째 조회) 앞에서 멈춘다
        doAnswer(
                        call -> {
                            if ("stale-refund".equals(Thread.currentThread().getName())
                                    && reads.incrementAndGet() == 2) {
                                claimed.countDown();
                                resume.await(10, TimeUnit.SECONDS);
                            }
                            // 저장소는 JDK 프록시라 callRealMethod 대신 스파이의 위임 답변을 쓴다
                            return mockingDetails(refundRepository)
                                    .getMockCreationSettings()
                                    .getDefaultAnswer()
                                    .answer(call);
                        })
                .when(refundRepository)
                .findById(refund.getId());
        when(toss.getPayment(key(orderRef)))
                .thenReturn(new TossResult.Success(tossPayment(refund, "DONE", false)));
        when(toss.cancel(any(), any(), eq(refund.getRefundRequestId()), any()))
                .thenAnswer(
                        call -> {
                            if (calls.incrementAndGet() == 1) {
                                resume.countDown();
                                staleCalled.await(1, TimeUnit.SECONDS);
                                return new TossResult.NotSent("연결 실패");
                            }
                            staleCalled.countDown();
                            newerDone.await(5, TimeUnit.SECONDS);
                            return new TossResult.Unknown("시간 초과");
                        });

        ExecutorService pool =
                Executors.newSingleThreadExecutor(task -> new Thread(task, "stale-refund"));
        try {
            Future<?> stale = pool.submit(() -> executor.execute(refund));
            assertThat(claimed.await(10, TimeUnit.SECONDS)).isTrue();
            makeDue(refund);
            executor.execute(refund);
            newerDone.countDown();
            stale.get(20, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(calls).hasValue(1);
        assertThat(cancelCalls(refund)).isEqualTo(1);
        assertThat(results(orderRef)).isEmpty();
    }

    @Test
    @DisplayName("[REF-EXEC-01] 잠금을 기다리다 선점을 잃은 실행은 검증 실패로 다른 실행의 UNKNOWN 예약을 FAILED로 덮지 않는다")
    void staleValidationFailureKeepsNewerReservation() throws Exception {
        String orderRef = newOrderRef();
        long paymentId = approved(orderRef, true);
        Refund refund = receive(orderRef, paymentId, orderRef + "-S1", 4000);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection lock = lockPayment(paymentId)) {
            Future<?> stale = pool.submit(() -> executor.execute(refund));
            awaitLockWaiters(1);
            jdbc.update(
                    "UPDATE refund SET status = 'UNKNOWN', attempt_count = attempt_count + 1,"
                            + " check_deadline_at = ? WHERE id = ?",
                    Timestamp.from(Instant.now().plus(Duration.ofHours(1))),
                    refund.getId());
            try (PreparedStatement full =
                    lock.prepareStatement(
                            "UPDATE payment SET refunded_amount = amount, status = 'REFUNDED'"
                                    + " WHERE id = ?")) {
                full.setLong(1, paymentId);
                full.executeUpdate();
            }
            lock.commit();
            stale.get(20, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(refund(refund.getRefundRequestId()))
                .containsEntry("status", "UNKNOWN")
                .containsEntry("result_version", 0);
        assertThat(results(orderRef)).isEmpty();
        verify(toss, never()).cancel(any(), any(), any(), any());
    }

    private long twoSellerPayment(String orderRef) {
        payments.create(
                new CreatePaymentRequest(
                        orderRef,
                        UUID.fromString(BUYER),
                        AMOUNT,
                        OffsetDateTime.now().plusMinutes(10),
                        List.of(
                                new SellerAmountRequest(
                                        orderRef + "-S1",
                                        UUID.randomUUID(),
                                        10000L,
                                        new BigDecimal("0.1000")),
                                new SellerAmountRequest(
                                        orderRef + "-S2",
                                        UUID.randomUUID(),
                                        20000L,
                                        new BigDecimal("0.1000")))));
        long paymentId =
                jdbc.queryForObject(
                        "SELECT id FROM payment WHERE order_ref = ?", Long.class, orderRef);
        approve(paymentId, orderRef, true);
        return paymentId;
    }

    /** 실행이 결제 잠금 앞에서 멈춘 상황을 만든다. pg_call FK는 막지 않는 잠금이다. 호출자가 rollback으로 푼다. */
    private Connection lockPayment(long paymentId) throws Exception {
        Connection connection = dataSource.getConnection();
        connection.setAutoCommit(false);
        try (PreparedStatement lock =
                connection.prepareStatement(
                        "SELECT id FROM payment WHERE id = ? FOR NO KEY UPDATE")) {
            lock.setLong(1, paymentId);
            lock.executeQuery();
        }
        return connection;
    }

    private void awaitLockWaiters(int expected) throws Exception {
        for (int i = 0; i < 200; i++) {
            Integer waiting =
                    jdbc.queryForObject(
                            "SELECT count(*) FROM pg_stat_activity"
                                    + " WHERE datname = current_database() AND wait_event_type = 'Lock'",
                            Integer.class);
            if (waiting >= expected) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("결제 잠금 대기가 " + expected + "건이 되지 않았다");
    }

    private int cancelCalls(Refund refund) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM pg_call WHERE kind = 'CANCEL' AND idempotency_key = ?",
                Integer.class,
                refund.getRefundRequestId());
    }

    private long secondsUntilNextAttempt(Refund refund) {
        Timestamp at =
                jdbc.queryForObject(
                        "SELECT next_attempt_at FROM refund WHERE id = ?",
                        Timestamp.class,
                        refund.getId());
        return Duration.between(Instant.now(), at.toInstant()).getSeconds();
    }

    private void expireDeadline(Refund refund) {
        jdbc.update(
                "UPDATE refund SET check_deadline_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)),
                refund.getId());
    }

    private static long deadlineLogs(CapturedOutput output, Refund refund) {
        return output.getAll()
                .lines()
                .filter(line -> line.contains("payment.refund.deadline"))
                .filter(line -> line.contains("refundRequestId=" + refund.getRefundRequestId()))
                .count();
    }
}
