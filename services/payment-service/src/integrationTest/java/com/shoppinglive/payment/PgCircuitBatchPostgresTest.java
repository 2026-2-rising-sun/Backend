package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.payment.payment.service.ApprovalService.ApproveCommand;
import com.shoppinglive.payment.refund.entity.Refund;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

/**
 * 스케줄러 3종은 PG마다 따로 묶음을 집는다. 막힌 PG의 대상이 묶음 한도를 채워도 다른 PG 대상은 이번 주기에 처리된다(ADR 0337-6, PAY-CB-07). 묶음
 * 크기를 2로 줄여 막힌 PG 대상 2건으로 한도를 채운다.
 */
@TestPropertySource(
        properties = {
            "payment.recovery.poll-batch-size=2",
            "payment.refunds.compensation.batch-size=2"
        })
@ExtendWith(OutputCaptureExtension.class)
class PgCircuitBatchPostgresTest extends PgCircuitPostgresTestSupport {
    /** MOCK_2 대상보다 먼저 차례가 된 토스 결과 불명 결제. */
    ApproveCommand earlierTossUnknown() {
        return unknown("now() - INTERVAL '1' MINUTE", "now() + INTERVAL '30' MINUTE");
    }

    /** MOCK_2 대상보다 먼저 차례가 된 토스 결제의 환불. */
    Refund earlierTossRefund(String purpose, long amount) {
        Refund refund = receive(approved(), purpose, amount);
        jdbc.update(
                "UPDATE refund SET next_attempt_at = now() - INTERVAL '1' MINUTE WHERE id = ?",
                refund.getId());
        return refund;
    }

    ApproveCommand onPg(String pgProvider, ApproveCommand c) {
        jdbc.update(
                "UPDATE payment SET pg_provider = ? WHERE order_ref = ?", pgProvider, c.orderRef());
        return c;
    }

    @Test
    @DisplayName(
            "[PAY-CB-07] 조회기: 토스 OPEN에서 토스 대상이 묶음을 채워도 MOCK_2 결제를 이번 주기에 조회하고, 토스 대상은 조회하지 않는다")
    void pollerReachesHealthyPgPastOpenPgBatch() {
        List<ApproveCommand> toss = List.of(earlierTossUnknown(), earlierTossUnknown());
        ApproveCommand mock2 = onMock2(dueUnknown());
        List<Map<String, Object>> tossBefore =
                toss.stream().map(c -> paymentRow(c.orderRef())).toList();
        pgToss().transitionToOpenState();

        poller.poll();

        assertThat(PG2.count("GET /v1/payments/" + mock2.paymentKey())).isEqualTo(1);
        assertThat(PG.requests()).isEmpty();
        assertThat(toss.stream().map(c -> paymentRow(c.orderRef())).toList()).isEqualTo(tossBefore);
        // 막힌 PG는 대상을 조회하지 않으므로 건마다 허가를 요청하지도 않는다
        assertThat(pgToss().getMetrics().getNumberOfNotPermittedCalls()).isZero();
    }

    @Test
    @DisplayName("[PAY-CB-07] 조회기: 토스 HALF_OPEN 허용 수를 다른 호출이 모두 쓰고 있어도 MOCK_2 결제를 이번 주기에 조회한다")
    void pollerReachesHealthyPgPastHalfOpenPgWithoutPermits() {
        List<ApproveCommand> toss = List.of(earlierTossUnknown(), earlierTossUnknown());
        ApproveCommand mock2 = onMock2(dueUnknown());
        List<Map<String, Object>> tossBefore =
                toss.stream().map(c -> paymentRow(c.orderRef())).toList();
        halfOpen();
        assertThat(takeAllHalfOpenPermits()).isEqualTo(5);

        poller.poll();

        assertThat(PG2.count("GET /v1/payments/" + mock2.paymentKey())).isEqualTo(1);
        assertThat(PG.requests()).isEmpty();
        assertThat(toss.stream().map(c -> paymentRow(c.orderRef())).toList()).isEqualTo(tossBefore);
    }

    @Test
    @DisplayName("[PAY-CB-07] 고객 환불 재처리: 토스 OPEN에서 토스 환불이 묶음을 채워도 MOCK_2 결제의 환불을 이번 주기에 실행한다")
    void userRefundRetryReachesHealthyPgPastOpenPgBatch() {
        List<Refund> toss =
                List.of(
                        earlierTossRefund("USER_REFUND", 4000),
                        earlierTossRefund("USER_REFUND", 4000));
        ApproveCommand payment = onMock2(approved());
        Refund mock2 = receive(payment, "USER_REFUND", 4000);
        makeDue(mock2);
        List<Map<String, Object>> tossBefore = toss.stream().map(this::refundRow).toList();
        pgToss().transitionToOpenState();

        userRefunds.retryDue();

        assertThat(PG2.count("POST /v1/payments/" + payment.paymentKey() + "/cancel")).isEqualTo(1);
        assertThat(PG.requests()).isEmpty();
        assertThat(toss.stream().map(this::refundRow).toList()).isEqualTo(tossBefore);
        assertThat(pgToss().getMetrics().getNumberOfNotPermittedCalls()).isZero();
    }

    @Test
    @DisplayName("[PAY-CB-07] 시스템 보상 재처리: 토스 OPEN에서 토스 보상이 묶음을 채워도 MOCK_2 결제의 보상을 이번 주기에 실행한다")
    void compensationRetryReachesHealthyPgPastOpenPgBatch() {
        List<Refund> toss =
                List.of(
                        earlierTossRefund("SYSTEM_COMPENSATION", AMOUNT),
                        earlierTossRefund("SYSTEM_COMPENSATION", AMOUNT));
        ApproveCommand payment = onMock2(approved());
        Refund mock2 = receive(payment, "SYSTEM_COMPENSATION", AMOUNT);
        makeDue(mock2);
        List<Map<String, Object>> tossBefore = toss.stream().map(this::refundRow).toList();
        pgToss().transitionToOpenState();

        compensationRetry.run();

        assertThat(PG2.count("POST /v1/payments/" + payment.paymentKey() + "/cancel")).isEqualTo(1);
        assertThat(PG.requests()).isEmpty();
        assertThat(toss.stream().map(this::refundRow).toList()).isEqualTo(tossBefore);
        assertThat(pgToss().getMetrics().getNumberOfNotPermittedCalls()).isZero();
    }

    @Test
    @DisplayName(
            "[PAY-CB-07] 알 수 없는 pg_provider 대상도 스케줄러 3종이 따로 집어, 서킷에 막히지 않고 PG를 정할 수 없는 시도 처리로 넘긴다(PG 호출 없음)")
    void unknownPgRowsReachUnresolvedPgPath(CapturedOutput output) {
        ApproveCommand unknown = onPg("PG_X", dueUnknown());
        ApproveCommand refunded = approved();
        Refund refund = receive(refunded, "USER_REFUND", 4000);
        makeDue(refund);
        onPg("PG_X", refunded);
        ApproveCommand compensated = approved();
        Refund compensation = receive(compensated, "SYSTEM_COMPENSATION", AMOUNT);
        makeDue(compensation);
        onPg("PG_X", compensated);
        pgToss().transitionToOpenState();
        pgMock2().transitionToOpenState();

        poller.poll();
        userRefunds.retryDue();
        compensationRetry.run();

        for (ApproveCommand c : List.of(unknown, refunded, compensated)) {
            assertThat(output)
                    .contains(
                            "PG를 정할 수 없어 호출하지 않는다: paymentId="
                                    + paymentId(c.orderRef())
                                    + ", pgProvider=PG_X");
        }
        assertThat(PG.requests()).isEmpty();
        assertThat(PG2.requests()).isEmpty();
    }
}
