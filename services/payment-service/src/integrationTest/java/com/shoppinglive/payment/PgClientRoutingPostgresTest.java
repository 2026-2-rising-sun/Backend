package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.shoppinglive.payment.client.toss.TossResult;
import com.shoppinglive.payment.payment.service.ApprovalService.ApproveCommand;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PgClientRoutingPostgresTest extends RecoveryPostgresTestSupport {
    @Test
    @DisplayName("[PAY-ROUTE-03] 모르는 저장 PG는 요청을 보내지 않고 실패한다")
    void unknownProviderNeverCallsPg() {
        ApproveCommand c = newPayment();
        jdbc.update("UPDATE payment SET pg_provider='UNKNOWN_PG' WHERE order_ref=?", c.orderRef());
        when(toss.confirm(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(new TossResult.NotSent("test"));
        assertThatThrownBy(() -> approvals.approve(c)).isInstanceOf(IllegalArgumentException.class);
        verify(toss, never()).confirm(anyString(), anyString(), anyLong(), anyString());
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
