package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.payment.payment.service.ApprovalService.ApproveCommand;
import com.shoppinglive.payment.payment.service.PaymentOutcomeService.Compensation;
import com.shoppinglive.payment.refund.entity.Refund;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 스케줄러·최초 실행·보상 취소는 결제의 pg_provider가 가리키는 PG의 서킷 허가를 받는다(PAY-CB-07, PAY-ROUTE-03). */
class PgCircuitProviderPostgresTest extends PgCircuitPostgresTestSupport {
    static final String PAYMENTS = "GET /v1/payments/";

    @Test
    @DisplayName("[PAY-CB-07] 조회기는 결제마다 그 PG의 서킷을 본다. 토스가 OPEN이어도 MOCK_2 결제는 MOCK_2로 조회하고, 반대도 같다")
    void pollerUsesEachPaymentsCircuit() {
        ApproveCommand toss = dueUnknown();
        ApproveCommand mock2 = onMock2(dueUnknown());
        Map<String, Object> tossBefore = paymentRow(toss.orderRef());
        pgToss().transitionToOpenState();

        poller.poll();

        assertThat(PG2.count(PAYMENTS + mock2.paymentKey())).isEqualTo(1);
        assertThat(PG.requests()).isEmpty();
        assertThat(paymentRow(toss.orderRef())).isEqualTo(tossBefore);

        pgToss().transitionToClosedState();
        pgMock2().transitionToOpenState();
        jdbc.update(
                "UPDATE payment SET next_check_at = now() WHERE order_ref IN (?, ?)",
                toss.orderRef(),
                mock2.orderRef());
        Map<String, Object> mock2Before = paymentRow(mock2.orderRef());

        poller.poll();

        assertThat(PG.count(PAYMENTS + toss.paymentKey())).isEqualTo(1);
        assertThat(PG2.requests()).hasSize(1);
        assertThat(paymentRow(mock2.orderRef())).isEqualTo(mock2Before);
    }

    @Test
    @DisplayName("[PAY-CB-07] 고객 환불·시스템 보상은 결제의 PG 서킷을 본다. 토스가 OPEN이어도 MOCK_2 결제의 환불은 MOCK_2로 나간다")
    void refundsUseEachPaymentsCircuit() {
        ApproveCommand payment = onMock2(approved());
        Refund refund = receive(payment, "USER_REFUND", 4000);
        ApproveCommand compensated = onMock2(approved());
        Refund compensation = receive(compensated, "SYSTEM_COMPENSATION", AMOUNT);
        pgToss().transitionToOpenState();

        userRefunds.execute(refund);
        compensations.execute(compensation);

        assertThat(PG2.count("POST /v1/payments/" + payment.paymentKey() + "/cancel")).isEqualTo(1);
        assertThat(PG2.count("POST /v1/payments/" + compensated.paymentKey() + "/cancel"))
                .isEqualTo(1);
        assertThat(PG.requests()).isEmpty();
    }

    @Test
    @DisplayName("[PAY-CB-07] pgMock2가 OPEN이면 토스가 CLOSED여도 MOCK_2 결제의 환불·보상은 아무것도 바꾸지 않는다")
    void refundsSkipWhenTheirPgIsOpen() {
        Refund refund = receive(onMock2(approved()), "USER_REFUND", 4000);
        Refund compensation = receive(onMock2(approved()), "SYSTEM_COMPENSATION", AMOUNT);
        Map<String, Object> refundBefore = refundRow(refund);
        Map<String, Object> compensationBefore = refundRow(compensation);
        long calls = pgCallCount();
        pgMock2().transitionToOpenState();

        userRefunds.execute(refund);
        compensations.execute(compensation);

        assertThat(refundRow(refund)).isEqualTo(refundBefore);
        assertThat(refundRow(compensation)).isEqualTo(compensationBefore);
        assertThat(pgCallCount()).isEqualTo(calls);
        assertThat(PG.requests()).isEmpty();
        assertThat(PG2.requests()).isEmpty();
    }

    @Test
    @DisplayName("[PAY-CB-02] 보상 취소는 결제의 PG 서킷 허가를 본다. pgMock2가 OPEN이면 MOCK_2 결제의 보상 취소를 미룬다")
    void compensationUsesPaymentsCircuit() {
        ApproveCommand c = newPayment();
        approvals.start(c);
        onMock2(c);
        long id = paymentId(c.orderRef());
        pgMock2().transitionToOpenState();

        assertThat(outcomes.compensate(id, c.pgOrderId(), c.paymentKey()))
                .isEqualTo(Compensation.DEFERRED);

        assertThat(paymentRow(c.orderRef())).containsEntry("status", "APPROVING");
        assertThat(PG.requests()).isEmpty();
        assertThat(PG2.requests()).isEmpty();
    }
}
