package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shoppinglive.payment.client.PgClient;
import com.shoppinglive.payment.client.PgClients;
import com.shoppinglive.payment.client.PgProvider;
import com.shoppinglive.payment.client.toss.TossResult;
import com.shoppinglive.payment.payment.entity.Payment;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class PgClientRoutingTest {
    final PgClient toss = mock(PgClient.class);
    final PgClient mock2 = mock(PgClient.class);
    final PgClients clients = new PgClients(toss, mock2);

    @ParameterizedTest
    @EnumSource(PgProvider.class)
    @DisplayName("[PAY-ROUTE-03] 저장된 PG에 해당하는 클라이언트만 선택한다")
    void routesStoredProvider(PgProvider provider) {
        Payment payment = mock(Payment.class);
        when(payment.getPgProvider()).thenReturn(provider.name());
        assertThatCode(
                        () -> {
                            assertThat(clients.forProvider(provider))
                                    .isSameAs(provider == PgProvider.TOSS ? toss : mock2);
                            assertThat(clients.forPayment(payment))
                                    .isSameAs(provider == PgProvider.TOSS ? toss : mock2);
                        })
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("[PAY-ROUTE-03] 모르는 PG는 토스로 대체하지 않고 실패한다")
    void unknownProviderFails() {
        Payment payment = mock(Payment.class);
        when(payment.getPgProvider()).thenReturn("TYPO");
        assertThatCode(() -> clients.forPayment(payment))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("[PAY-ROUTE-03] MOCK_2 설정이 없으면 토스로 대체하지 않는다")
    void missingMockFails() {
        PgClients unconfigured = new PgClients(toss, null);
        assertThatCode(() -> unconfigured.forProvider(PgProvider.MOCK_2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MOCK_2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"MOCK_2", "TYPO"})
    @DisplayName(
            "[PAY-ROUTE-03] 복구 경로는 미설정 MOCK_2와 모르는 PG를 모두 정할 수 없음(null)으로 보고, 그 시도는 아무 PG도 부르지 않고 NotSent다")
    void unresolvedProviderIsNotSent(String stored) {
        PgClients unconfigured = new PgClients(toss, null);
        Payment payment = mock(Payment.class);
        when(payment.getPgProvider()).thenReturn(stored);

        PgProvider provider = unconfigured.providerOrNull(payment);

        assertThat(provider).isNull();
        PgClient client = unconfigured.forClaim(provider);
        assertThat(client.getPayment("pk")).isInstanceOf(TossResult.NotSent.class);
        assertThat(client.cancel("pk", "사유", "key")).isInstanceOf(TossResult.NotSent.class);
        assertThat(client.cancel("pk", "사유", "key", 100L)).isInstanceOf(TossResult.NotSent.class);
        verifyNoInteractions(toss, mock2);
    }
}
