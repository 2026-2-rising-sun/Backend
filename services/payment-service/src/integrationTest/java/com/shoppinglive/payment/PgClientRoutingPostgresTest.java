package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.shoppinglive.payment.client.PgClients;
import com.shoppinglive.payment.client.toss.TossResult;
import com.shoppinglive.payment.payment.service.ApprovalService.ApproveCommand;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class PgClientRoutingPostgresTest extends RecoveryPostgresTestSupport {
    @Autowired PgClients pgClients;

    @Test
    @DisplayName("[PAY-ROUTE-03] 승인 선점 시점의 PG를 보존해 이후 변경된 값으로 보내지 않는다")
    void approvalUsesClaimedProvider() {
        ApproveCommand c = newPayment();
        jdbc.update("UPDATE payment SET pg_provider='MOCK_2' WHERE order_ref=?", c.orderRef());
        var attempt =
                (com.shoppinglive.payment.payment.service.ApprovalService.Attempt)
                        approvals.start(c);
        jdbc.update("UPDATE payment SET pg_provider='TOSS' WHERE order_ref=?", c.orderRef());
        when(toss.confirm(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(new TossResult.NotSent("test"));
        when(mock2.confirm(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(new TossResult.NotSent("test"));
        approvals.process(attempt);
        verify(mock2).confirm(anyString(), anyString(), anyLong(), anyString());
        verify(toss, never()).confirm(anyString(), anyString(), anyLong(), anyString());
    }

    @Test
    @DisplayName("[PAY-ROUTE-03] 모르는 저장 PG는 요청을 보내지 않고 실패한다")
    void unknownProviderNeverCallsPg() {
        ApproveCommand c = newPayment();
        jdbc.update("UPDATE payment SET pg_provider='UNKNOWN_PG' WHERE order_ref=?", c.orderRef());
        when(toss.confirm(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(new TossResult.NotSent("test"));
        assertThatThrownBy(() -> approvals.approve(c)).isInstanceOf(IllegalArgumentException.class);
        assertThat(status(c.orderRef())).isEqualTo("CREATED");
        assertThat(pgCalls(c.orderRef())).isEmpty();
        verify(toss, never()).confirm(anyString(), anyString(), anyLong(), anyString());
        verifyNoInteractions(mock2);
    }

    @Test
    @DisplayName("[PAY-ROUTE-03] 알 수 없는 PG의 보상 취소는 결제와 호출 기록을 바꾸지 않는다")
    void invalidProviderDoesNotCancel() {
        ApproveCommand c = approving();
        long id = paymentId(c.orderRef());
        jdbc.update("UPDATE payment SET pg_provider='UNKNOWN_PG' WHERE id=?", id);
        assertThatThrownBy(() -> outcomes.compensate(id, c.pgOrderId(), c.paymentKey()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(status(c.orderRef())).isEqualTo("APPROVING");
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:UNKNOWN");
        verifyNoInteractions(mock2);
    }

    @Test
    @DisplayName("[LED-06] MOCK_2 승인 분개의 보관금에는 결제의 PG가 기록된다")
    void approvalLedgerUsesStoredProvider() {
        ApproveCommand c = newPayment();
        jdbc.update("UPDATE payment SET pg_provider='MOCK_2' WHERE order_ref=?", c.orderRef());
        when(mock2.confirm(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(new TossResult.Success(done(c)));
        approvals.approve(c);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT e.pg_provider FROM ledger_entry e JOIN ledger_journal j ON j.id=e.journal_id WHERE j.ref_type='PAYMENT_APPROVED' AND j.ref_id=? AND e.account='PG_CUSTODY'",
                                String.class,
                                String.valueOf(paymentId(c.orderRef()))))
                .isEqualTo("MOCK_2");
        verify(toss, never()).confirm(anyString(), anyString(), anyLong(), anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNKNOWN_PG", "MOCK_2"})
    @DisplayName(
            "[PAY-ROUTE-03][PAY-RECOVER-03] PG를 정할 수 없는 불명 조회는 PG를 부르지 않고 다음 조회 시각만 기존 간격대로 미룬다")
    void unresolvedProviderDefersQuery(String provider, CapturedOutput output) {
        ApproveCommand c = unknown(Duration.ofSeconds(1));
        long id = paymentId(c.orderRef());

        try (var pg = UnresolvedPg.of(provider, id, jdbc, pgClients)) {
            poller.poll();
        }

        assertThat(secondsToNextCheck(c.orderRef())).isBetween(25.0, 31.0);
        assertThat(status(c.orderRef())).isEqualTo("UNKNOWN");
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:UNKNOWN");
        assertThat(UnresolvedPg.causeLogs(output.getAll(), id, provider)).isEqualTo(1);
        verify(toss, never()).getPayment(anyString());
        verifyNoInteractions(mock2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNKNOWN_PG", "MOCK_2"})
    @DisplayName(
            "[PAY-ROUTE-03][PAY-RECOVER-04] PG를 정할 수 없어도 조회 마감이 지나면 조회 대상에서 빼고 마감 ERROR를 1번 남긴다")
    void unresolvedProviderStopsAtDeadline(String provider, CapturedOutput output) {
        ApproveCommand c = unknown(Duration.ofMinutes(31));
        long id = paymentId(c.orderRef());

        try (var pg = UnresolvedPg.of(provider, id, jdbc, pgClients)) {
            poller.poll();
            poller.poll();
        }

        assertThat(payment(c.orderRef()).get("next_check_at")).isNull();
        assertThat(status(c.orderRef())).isEqualTo("UNKNOWN");
        assertThat(pgCalls(c.orderRef())).containsExactly("CONFIRM:UNKNOWN");
        assertThat(
                        output.getAll()
                                .lines()
                                .filter(
                                        l ->
                                                l.contains(
                                                        "payment.recovery.deadline paymentId="
                                                                + id
                                                                + " "))
                                .count())
                .isEqualTo(1);
        verify(toss, never()).getPayment(anyString());
        verifyNoInteractions(mock2);
    }

    @Test
    @DisplayName("[PAY-ROUTE-03] MOCK_2 결제의 승인은 MOCK_2로만 간다")
    void confirmUsesStoredProvider() {
        ApproveCommand c = newPayment();
        jdbc.update("UPDATE payment SET pg_provider='MOCK_2' WHERE order_ref=?", c.orderRef());
        when(toss.confirm(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(new TossResult.NotSent("test"));
        when(mock2.confirm(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(new TossResult.NotSent("test"));
        approvals.approve(c);
        verify(mock2).confirm(anyString(), anyString(), anyLong(), anyString());
        verify(toss, never()).confirm(anyString(), anyString(), anyLong(), anyString());
    }

    @Test
    @DisplayName("[PAY-ROUTE-03] 결과 불명 조회는 저장된 PG로만 간다")
    void unknownUsesStoredProvider() {
        ApproveCommand c = unknown(Duration.ofSeconds(1));
        jdbc.update("UPDATE payment SET pg_provider='MOCK_2' WHERE order_ref=?", c.orderRef());
        when(toss.getPayment(c.paymentKey())).thenReturn(new TossResult.NotSent("test"));
        when(mock2.getPayment(c.paymentKey())).thenReturn(new TossResult.NotSent("test"));
        poller.poll();
        verify(mock2).getPayment(c.paymentKey());
        verify(toss, never()).getPayment(c.paymentKey());
    }

    @Test
    @DisplayName("[PAY-ROUTE-03] 승인 응답 불일치 보상 취소는 저장된 PG로만 간다")
    void compensationUsesStoredProvider() {
        ApproveCommand c = approving();
        long id = paymentId(c.orderRef());
        jdbc.update("UPDATE payment SET pg_provider='MOCK_2' WHERE id=?", id);
        when(toss.cancel(anyString(), anyString(), anyString()))
                .thenReturn(new TossResult.NotSent("test"));
        when(mock2.cancel(anyString(), anyString(), anyString()))
                .thenReturn(new TossResult.NotSent("test"));
        outcomes.compensate(id, c.pgOrderId(), c.paymentKey());
        verify(mock2).cancel(anyString(), anyString(), anyString());
        verify(toss, never()).cancel(anyString(), anyString(), anyString());
    }
}
