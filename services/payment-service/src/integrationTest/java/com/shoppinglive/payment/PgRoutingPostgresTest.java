package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shoppinglive.payment.config.PaymentError;
import com.shoppinglive.payment.config.PaymentException;
import com.shoppinglive.payment.payment.dto.CreatePaymentRequest;
import com.shoppinglive.payment.payment.dto.SellerAmountRequest;
import com.shoppinglive.payment.payment.entity.Payment;
import com.shoppinglive.payment.payment.service.ApprovalResult;
import com.shoppinglive.payment.payment.service.ApprovalService.ApproveCommand;
import com.shoppinglive.payment.payment.service.PaymentService;
import com.shoppinglive.payment.refund.entity.Refund;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** 새 결제·결제창의 PG 선택(PAY-ROUTE-01·02·06)과 차단 플래그의 효과(PAY-ROUTE-05)를 실제 PostgreSQL·서킷 빈으로 확인한다. */
class PgRoutingPostgresTest extends PgCircuitPostgresTestSupport {
    static final String CONFIRM = "POST /v1/payments/confirm";
    static final String DECLINE = "{\"code\":\"REJECT_CARD_PAYMENT\",\"message\":\"거절\"}";

    @Test
    @DisplayName("[PAY-ROUTE-01] 토스 서킷이 OPEN이면 새 결제는 MOCK_2로 정해지고 첫 결제창은 -1이다")
    void newPaymentGoesToMock2WhenTossOpen() {
        pgToss().transitionToOpenState();

        ApproveCommand c = newPayment();

        assertThat(pgProvider(c.orderRef())).isEqualTo("MOCK_2");
        assertThat(payments.get(c.orderRef()).getPgOrderId()).isEqualTo(c.orderRef() + "-1");
    }

    @Test
    @DisplayName("[PAY-ROUTE-01] 토스 서킷이 HALF_OPEN이어도 새 결제는 2순위 MOCK_2다")
    void newPaymentSkipsHalfOpenToss() {
        halfOpen();

        assertThat(pgProvider(newPayment().orderRef())).isEqualTo("MOCK_2");
    }

    @Test
    @DisplayName("[PAY-ROUTE-01] 두 서킷이 CLOSED이고 차단이 없으면 새 결제는 TOSS다")
    void newPaymentGoesToTossWhenHealthy() {
        assertThat(pgProvider(newPayment().orderRef())).isEqualTo("TOSS");
    }

    @Test
    @DisplayName(
            "[PAY-ROUTE-01][PAY-ROUTE-06] 서킷에 막힌 승인 뒤 결제창을 다시 열면 MOCK_2로 바뀌고 다음 승인은 MOCK_2로만 간다")
    void blockedApprovalThenCheckoutMovesToMock2() {
        ApproveCommand c = newPayment();
        pgToss().transitionToOpenState();
        assertThat(approvals.approve(c)).isInstanceOf(ApprovalResult.PgUnavailable.class);

        Payment reopened = payments.openCheckout(c.orderRef());

        assertThat(reopened.getPgProvider()).isEqualTo("MOCK_2");
        assertThat(reopened.getPgOrderId()).isEqualTo(c.orderRef() + "-2");
        PG2.respond(400, DECLINE);
        approvals.approve(
                new ApproveCommand(
                        c.orderRef(), BUYER, c.paymentKey(), c.orderRef() + "-2", AMOUNT));
        assertThat(PG2.count(CONFIRM)).isEqualTo(1);
        assertThat(PG.requests()).isEmpty();
    }

    static Stream<Arguments> judgementTable() {
        return Stream.of(
                Arguments.of("CONFIRM 기록 없음", List.of(), "MOCK_2"),
                Arguments.of("NOT_SENT·응답 없음(서킷 차단·연결 실패)", List.of("CONFIRM:NOT_SENT:"), "MOCK_2"),
                Arguments.of("DECLINED", List.of("CONFIRM:DECLINED:400"), "MOCK_2"),
                Arguments.of("NOT_SENT·응답 있음(401)", List.of("CONFIRM:NOT_SENT:401"), "TOSS"),
                Arguments.of("UNKNOWN·응답 없음(호출 전 기록·타임아웃)", List.of("CONFIRM:UNKNOWN:"), "TOSS"),
                Arguments.of("UNKNOWN·500", List.of("CONFIRM:UNKNOWN:500"), "TOSS"),
                Arguments.of("SUCCESS", List.of("CONFIRM:SUCCESS:200"), "TOSS"),
                Arguments.of(
                        "NOT_SENT·응답 없음 + DECLINED",
                        List.of("CONFIRM:NOT_SENT:", "CONFIRM:DECLINED:400"),
                        "MOCK_2"),
                Arguments.of(
                        "DECLINED + UNKNOWN",
                        List.of("CONFIRM:DECLINED:400", "CONFIRM:UNKNOWN:"),
                        "TOSS"),
                Arguments.of(
                        "NOT_SENT·응답 없음 + NOT_SENT·401",
                        List.of("CONFIRM:NOT_SENT:", "CONFIRM:NOT_SENT:401"),
                        "TOSS"),
                Arguments.of(
                        "CONFIRM이 아닌 기록만(CANCEL UNKNOWN, QUERY SUCCESS)",
                        List.of("CANCEL:UNKNOWN:", "QUERY:SUCCESS:200"),
                        "MOCK_2"));
    }

    @ParameterizedTest(name = "{0} → {2}")
    @MethodSource("judgementTable")
    @DisplayName("[PAY-ROUTE-06] 토스 OPEN에서 결제창을 열면 CONFIRM 기록 판정표대로 PG를 바꾸거나 유지하고, 회차는 어느 쪽이든 오른다")
    void checkoutFollowsJudgementTable(String name, List<String> calls, String expected) {
        ApproveCommand c = newPayment();
        calls.forEach(call -> insertCall(c.orderRef(), call));
        pgToss().transitionToOpenState();

        Payment reopened = payments.openCheckout(c.orderRef());

        assertThat(reopened.getPgProvider()).isEqualTo(expected);
        assertThat(reopened.getPgOrderId()).isEqualTo(c.orderRef() + "-2");
        assertThat(pgProvider(c.orderRef())).isEqualTo(expected);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT checkout_seq FROM payment WHERE order_ref = ?",
                                Integer.class,
                                c.orderRef()))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("[PAY-ROUTE-02] 두 PG 모두 쓸 수 없으면 새 결제는 503 PG_UNAVAILABLE이고 결제 행이 생기지 않는다")
    void newPaymentWithoutPgIsUnavailable() {
        pgToss().transitionToOpenState();
        pgMock2().transitionToOpenState();
        long before = paymentCount();

        assertUnavailable(this::newPayment);

        assertThat(paymentCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("[PAY-ROUTE-02] 두 PG 모두 쓸 수 없어도 같은 orderRef 재요청은 PG를 고르지 않고 기존 결제로 답한다(200)")
    void retryWithoutPgReturnsExistingPayment() {
        String orderRef = "PR-" + UUID.randomUUID().toString().substring(0, 13);
        var request = request(orderRef);
        assertThat(payments.create(request).isNew()).isTrue();
        pgToss().transitionToOpenState();
        pgMock2().transitionToOpenState();

        PaymentService.Created retried = payments.create(request);

        assertThat(retried.isNew()).isFalse();
        assertThat(retried.payment().getPgProvider()).isEqualTo("TOSS");
    }

    @Test
    @DisplayName(
            "[PAY-ROUTE-02] 두 PG 모두 쓸 수 없으면 다시 고를 수 있는 결제의 결제창은 503이고 checkout_seq·pg_order_id·pg_provider·updated_at이 그대로다")
    void reselectableCheckoutWithoutPgLeavesRowUntouched() {
        ApproveCommand c = newPayment();
        insertCall(c.orderRef(), "CONFIRM:NOT_SENT:");
        jdbc.update(
                "UPDATE payment SET updated_at = updated_at - INTERVAL '1' MINUTE WHERE order_ref = ?",
                c.orderRef());
        Map<String, Object> before = routingRow(c.orderRef());
        pgToss().transitionToOpenState();
        pgMock2().transitionToOpenState();

        assertUnavailable(() -> payments.openCheckout(c.orderRef()));

        assertThat(routingRow(c.orderRef())).isEqualTo(before);
    }

    @Test
    @DisplayName("[PAY-ROUTE-02] 두 PG 모두 쓸 수 없어도 다시 고를 수 없는 결제의 결제창은 저장된 PG로 열린다(201)")
    void notReselectableCheckoutWithoutPgKeepsStoredPg() {
        ApproveCommand c = newPayment();
        insertCall(c.orderRef(), "CONFIRM:UNKNOWN:");
        pgToss().transitionToOpenState();
        pgMock2().transitionToOpenState();

        Payment reopened = payments.openCheckout(c.orderRef());

        assertThat(reopened.getPgProvider()).isEqualTo("TOSS");
        assertThat(reopened.getPgOrderId()).isEqualTo(c.orderRef() + "-2");
    }

    @Test
    @DisplayName("[PAY-ROUTE-02] 두 PG 모두 쓸 수 없어도 만료·처리 중 결제의 결제창은 503이 아니라 기존 409다")
    void closedCheckoutWithoutPgIsStillClosed() {
        ApproveCommand expired = newPayment();
        jdbc.update(
                "UPDATE payment SET expires_at = now() - INTERVAL '1' SECOND WHERE order_ref = ?",
                expired.orderRef());
        ApproveCommand approving = newPayment();
        approvals.start(approving);
        pgToss().transitionToOpenState();
        pgMock2().transitionToOpenState();

        assertThatThrownBy(() -> payments.openCheckout(expired.orderRef()))
                .isInstanceOfSatisfying(
                        PaymentException.class,
                        e -> assertThat(e.error()).isEqualTo(PaymentError.PAYMENT_CLOSED));
        assertThatThrownBy(() -> payments.openCheckout(approving.orderRef()))
                .isInstanceOfSatisfying(
                        PaymentException.class,
                        e -> {
                            assertThat(e.error()).isEqualTo(PaymentError.PAYMENT_CLOSED);
                            assertThat(e.getMessage()).isEqualTo("결제를 처리하고 있습니다.");
                        });
    }

    @Test
    @DisplayName("[PAY-ROUTE-05] 다른 인스턴스가 DB에 토스 차단을 켜면 바로 새 결제·재선택 결제창이 MOCK_2이고, 끄면 바로 TOSS다")
    void blockFlagInDbAppliesImmediately() {
        ApproveCommand reselectable = newPayment();
        jdbc.update(
                "INSERT INTO pg_routing_block (pg_provider, blocked, updated_at) VALUES ('TOSS', true, now())");

        assertThat(pgProvider(newPayment().orderRef())).isEqualTo("MOCK_2");
        assertThat(payments.openCheckout(reselectable.orderRef()).getPgProvider())
                .isEqualTo("MOCK_2");

        jdbc.update("UPDATE pg_routing_block SET blocked = false WHERE pg_provider = 'TOSS'");

        assertThat(pgProvider(newPayment().orderRef())).isEqualTo("TOSS");
    }

    @Test
    @DisplayName("[PAY-ROUTE-05] 토스 차단이 켜져도 이미 토스로 정해진 결제의 승인과 환불은 토스로 나간다")
    void blockDoesNotStopExistingPaymentCalls() {
        ApproveCommand created = newPayment();
        ApproveCommand approved = approved();
        Refund refund = receive(approved, "USER_REFUND", 4000);
        jdbc.update(
                "INSERT INTO pg_routing_block (pg_provider, blocked, updated_at) VALUES ('TOSS', true, now())");
        PG.respond(400, DECLINE);

        approvals.approve(created);
        userRefunds.execute(refund);

        assertThat(PG.count(CONFIRM)).isEqualTo(1);
        assertThat(PG.count("POST /v1/payments/" + approved.paymentKey() + "/cancel")).isEqualTo(1);
        assertThat(PG2.requests()).isEmpty();
    }

    static void assertUnavailable(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        PaymentException.class,
                        e -> {
                            assertThat(e.error()).isEqualTo(PaymentError.PG_UNAVAILABLE);
                            assertThat(e.getMessage()).isEqualTo("지금 결제를 받을 수 있는 PG가 없습니다.");
                        });
    }

    CreatePaymentRequest request(String orderRef) {
        return new CreatePaymentRequest(
                orderRef,
                UUID.fromString(BUYER),
                AMOUNT,
                OffsetDateTime.now().plusMinutes(10),
                List.of(
                        new SellerAmountRequest(
                                orderRef + "-S1",
                                UUID.randomUUID(),
                                AMOUNT,
                                new BigDecimal("0.1000"))));
    }

    /** "종류:결과:HTTP 상태(비면 응답 없음)"를 이 결제의 현재 결제창 호출 기록으로 넣는다. */
    void insertCall(String orderRef, String call) {
        String[] parts = call.split(":", -1);
        jdbc.update(
                "INSERT INTO pg_call (payment_id, kind, pg_order_id, idempotency_key, outcome,"
                        + " http_status, requested_at)"
                        + " SELECT id, ?, pg_order_id, lower(?) || '-' || pg_order_id, ?, ?, now()"
                        + " FROM payment WHERE order_ref = ?",
                parts[0],
                parts[0],
                parts[1],
                parts[2].isEmpty() ? null : Integer.valueOf(parts[2]),
                orderRef);
    }

    String pgProvider(String orderRef) {
        return jdbc.queryForObject(
                "SELECT pg_provider FROM payment WHERE order_ref = ?", String.class, orderRef);
    }

    Map<String, Object> routingRow(String orderRef) {
        return jdbc.queryForMap(
                "SELECT status, checkout_seq, pg_order_id, pg_provider, updated_at FROM payment"
                        + " WHERE order_ref = ?",
                orderRef);
    }

    long paymentCount() {
        return jdbc.queryForObject("SELECT count(*) FROM payment", Long.class);
    }
}
