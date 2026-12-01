package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.payment.payment.service.ApprovalResult;
import com.shoppinglive.payment.payment.service.ApprovalService.ApproveCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * 서킷에 막힌 토스 호출부의 결과(PAY-CB-02). 스케줄러 3종(조회기·고객 환불·시스템 보상)은 {@link
 * PgCircuitSchedulerSkipPostgresTest}가 본다.
 */
@ExtendWith(OutputCaptureExtension.class)
class PgCircuitCallSitesPostgresTest extends PgCircuitPostgresTestSupport {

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
    @DisplayName("[PAY-CB-02] 막힌 승인 보상 취소는 기존대로 재시도 없이 ERROR로 사람 확인을 남긴다")
    void blockedCompensationCancelNeedsHuman(CapturedOutput output) {
        ApproveCommand c = newPayment();
        approvals.start(c);
        long id = paymentId(c.orderRef());
        pgToss().transitionToOpenState();

        assertThat(outcomes.compensate(id, c.pgOrderId(), c.paymentKey())).isTrue();

        assertThat(paymentRow(c.orderRef())).containsEntry("status", "CANCELED");
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:UNKNOWN", "CANCEL:NOT_SENT");
        assertThat(output.getAll()).contains("[사람 확인 필요] 보상 취소가 확정되지 않았다");
        assertThat(PG.requests()).isEmpty();
    }
}
