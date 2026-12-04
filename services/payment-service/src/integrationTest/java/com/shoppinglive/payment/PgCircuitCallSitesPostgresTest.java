package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shoppinglive.payment.payment.service.ApprovalResult;
import com.shoppinglive.payment.payment.service.ApprovalService.ApproveCommand;
import com.shoppinglive.payment.payment.service.PaymentOutcomeService.Compensation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 서킷에 막힌 토스 호출부의 결과(PAY-CB-02): 승인, 승인·조회의 보상 취소. 스케줄러 3종(조회기·고객 환불·시스템 보상)은 {@link
 * PgCircuitSchedulerSkipPostgresTest}가 본다. 승인 API는 응답 대기를 줄이지 않아 처리 결과 그대로 답한다.
 */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PgCircuitCallSitesPostgresTest extends PgCircuitPostgresTestSupport {
    static final String TOKEN = "payment-pg-circuit-postgres-credential-32";

    @Autowired MockMvc mvc;

    ResultActions approveApi(ApproveCommand c) throws Exception {
        return mvc.perform(
                post("/v1/internal/payments/{orderRef}/approval", c.orderRef())
                        .header("X-Service-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
                                {"buyerId":"%s","paymentKey":"%s","pgOrderId":"%s","amount":%d}
                                """
                                        .formatted(
                                                c.buyerId(),
                                                c.paymentKey(),
                                                c.pgOrderId(),
                                                c.amount())));
    }

    /** 금액이 결제와 다른 DONE 응답. 승인·조회 반영이 거부돼 보상 취소로 간다. */
    static String mismatchedDone(ApproveCommand c, String paymentKey) {
        return """
                {"paymentKey":"%s","orderId":"%s","status":"DONE","totalAmount":1}
                """
                .formatted(paymentKey, c.pgOrderId());
    }

    /** HALF_OPEN에서 허가를 하나만 남긴다. 첫 PG 호출이 그것을 쓰면 같은 실행의 다음 허가는 없다. */
    void halfOpenWithOnePermit() {
        halfOpen();
        for (int i = 0; i < 4; i++) {
            pgToss().tryAcquirePermission();
        }
    }

    String cancelOf(String paymentKey) {
        return "POST /v1/payments/" + paymentKey + "/cancel";
    }

    @Test
    @DisplayName("[PAY-CB-02] 막힌 승인은 지금의 NotSent 처리대로 CREATED로 돌아가고 결제창을 비우며 PG 불가(503)다")
    void blockedApprovalRevertsToCreated() {
        ApproveCommand c = newPayment();
        pgToss().transitionToOpenState();

        ApprovalResult result = approvals.approve(c);

        assertThat(result).isInstanceOf(ApprovalResult.PgUnavailable.class);
        assertThat(paymentRow(c.orderRef()))
                .containsEntry("status", "CREATED")
                .containsEntry("pg_order_id", null);
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:NOT_SENT");
        assertThat(PG.requests()).isEmpty();
    }

    @Test
    @DisplayName("[PAY-CB-02] 막힌 승인을 HTTP로 부르면 503 PG_UNAVAILABLE이다")
    void blockedApprovalApiAnswers503() throws Exception {
        ApproveCommand c = newPayment();
        pgToss().transitionToOpenState();

        approveApi(c)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("PG_UNAVAILABLE"));

        assertThat(PG.requests()).isEmpty();
    }

    @Test
    @DisplayName(
            "[PAY-CB-02] 보상 취소는 CANCELED 선점 전에 허가를 받는다. 허가가 없으면 결제·pg_call을 바꾸지 않고 WARN, 허가가 생기면 취소 1건으로 CANCELED다")
    void compensationWithoutPermitLeavesPaymentUntouched(CapturedOutput output) {
        ApproveCommand c = newPayment();
        approvals.start(c);
        long id = paymentId(c.orderRef());
        pgToss().transitionToOpenState();

        assertThat(outcomes.compensate(id, c.pgOrderId(), c.paymentKey()))
                .isEqualTo(Compensation.DEFERRED);

        assertThat(paymentRow(c.orderRef())).containsEntry("status", "APPROVING");
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:UNKNOWN");
        assertThat(output.getAll()).contains("PG 서킷이 막아 보상 취소를 미룬다");
        assertThat(PG.requests()).isEmpty();

        pgToss().transitionToClosedState();
        PG.respond(
                200,
                """
                {"paymentKey":"%s","orderId":"%s","status":"CANCELED","totalAmount":30000}
                """
                        .formatted(c.paymentKey(), c.pgOrderId()));

        assertThat(outcomes.compensate(id, c.pgOrderId(), c.paymentKey()))
                .isEqualTo(Compensation.CANCELED);

        assertThat(paymentRow(c.orderRef())).containsEntry("status", "CANCELED");
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:UNKNOWN", "CANCEL:SUCCESS");
        assertThat(PG.count(cancelOf(c.paymentKey()))).isEqualTo(1);
    }

    @Test
    @DisplayName(
            "[PAY-CB-02] 취소 대상 키가 저장된 키와 다르면 미루지 않고 기존대로 CANCELED 선점 뒤 취소를 시도하고, 실패면 두 키를 ERROR로 남긴다")
    void foreignKeyCompensationIsNotDeferred(CapturedOutput output) {
        ApproveCommand c = newPayment();
        approvals.start(c);
        long id = paymentId(c.orderRef());
        pgToss().transitionToOpenState();

        assertThat(outcomes.compensate(id, c.pgOrderId(), "pk-foreign"))
                .isEqualTo(Compensation.CANCELED);

        assertThat(paymentRow(c.orderRef())).containsEntry("status", "CANCELED");
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:UNKNOWN", "CANCEL:NOT_SENT");
        assertThat(output.getAll())
                .contains("[사람 확인 필요] 보상 취소가 확정되지 않았다")
                .contains("paymentKey=pk-foreign")
                .contains("storedPaymentKey=" + c.paymentKey());
        assertThat(PG.requests()).isEmpty();
    }

    @Test
    @DisplayName("[PAY-CB-02] 허가를 받고 보낸 보상 취소가 실패하면 기존대로 CANCELED이고 재시도 없이 ERROR로 사람 확인을 남긴다")
    void permittedCompensationFailureNeedsHuman(CapturedOutput output) {
        ApproveCommand c = newPayment();
        approvals.start(c);
        long id = paymentId(c.orderRef());

        assertThat(outcomes.compensate(id, c.pgOrderId(), c.paymentKey()))
                .isEqualTo(Compensation.CANCELED);

        assertThat(paymentRow(c.orderRef())).containsEntry("status", "CANCELED");
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:UNKNOWN", "CANCEL:UNKNOWN");
        assertThat(output.getAll()).contains("[사람 확인 필요] 보상 취소가 확정되지 않았다");
        assertThat(PG.count(cancelOf(c.paymentKey()))).isEqualTo(1);
    }

    @Test
    @DisplayName("[PAY-CB-02] 승인 응답이 맞지 않는데 보상 취소 허가가 없으면 결제는 APPROVING으로 남고 승인 API는 202 처리 중이다")
    void approvalCompensationDeferredAnswersAccepted() throws Exception {
        ApproveCommand c = newPayment();
        halfOpenWithOnePermit();
        PG.respond(200, mismatchedDone(c, c.paymentKey()));

        approveApi(c)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("PENDING"));

        assertThat(paymentRow(c.orderRef())).containsEntry("status", "APPROVING");
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:SUCCESS");
        assertThat(PG.requests()).containsExactly("POST /v1/payments/confirm");
    }

    @Test
    @DisplayName("[PAY-CB-02] 승인 응답의 키가 보낸 키와 다르면 허가가 없어도 미루지 않고 CANCELED로 닫는다(PG 호출은 승인 1건)")
    void approvalForeignKeyCompensationCloses(CapturedOutput output) {
        ApproveCommand c = newPayment();
        halfOpenWithOnePermit();
        PG.respond(200, mismatchedDone(c, "pk-foreign"));

        ApprovalResult result = approvals.approve(c);

        assertThat(result).isInstanceOf(ApprovalResult.Closed.class);
        assertThat(paymentRow(c.orderRef())).containsEntry("status", "CANCELED");
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:SUCCESS", "CANCEL:NOT_SENT");
        assertThat(output.getAll())
                .contains("paymentKey=pk-foreign")
                .contains("storedPaymentKey=" + c.paymentKey());
        assertThat(PG.requests()).containsExactly("POST /v1/payments/confirm");
    }

    @Test
    @DisplayName(
            "[PAY-CB-02] 조회기의 보상 취소가 허가 없이 미뤄지면 UNKNOWN으로 남고, 다음 주기에 허가가 있으면 취소 1건으로 CANCELED다")
    void pollerCompensationDeferredThenRetried() {
        ApproveCommand c = dueUnknown();
        halfOpenWithOnePermit();
        PG.respond(200, mismatchedDone(c, c.paymentKey()));

        poller.poll();

        assertThat(paymentRow(c.orderRef())).containsEntry("status", "UNKNOWN");
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:UNKNOWN", "QUERY:SUCCESS");
        assertThat(PG.requests()).hasSize(1);

        pgToss().transitionToClosedState();
        jdbc.update("UPDATE payment SET next_check_at = now() WHERE order_ref = ?", c.orderRef());
        poller.poll();

        assertThat(paymentRow(c.orderRef())).containsEntry("status", "CANCELED");
        assertThat(PG.count(cancelOf(c.paymentKey()))).isEqualTo(1);
    }
}
