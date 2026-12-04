package com.shoppinglive.payment.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shoppinglive.payment.payment.entity.Payment;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 결제의 pg_provider로 서킷을 고른다(PAY-CB-07). */
class PgCircuitsTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"PG_X"})
    @DisplayName(
            "[PAY-CB-07] pg_provider를 해석할 수 없는 결제는 서킷 허가 대상이 아니다. PG 서킷이 모두 열려 있어도 작업을 실행해 PG 해석 실패 처리 경로로 넘긴다")
    void unknownProviderIsNotGated(String pgProvider) {
        PgCircuit toss = new PgCircuit(CircuitBreaker.ofDefaults("pgTossTest"));
        PgCircuit mock2 = new PgCircuit(CircuitBreaker.ofDefaults("pgMock2Test"));
        toss.circuitBreaker().transitionToOpenState();
        mock2.circuitBreaker().transitionToOpenState();
        PgCircuits circuits =
                new PgCircuits(Map.of(PgProvider.TOSS, toss, PgProvider.MOCK_2, mock2));
        Payment payment = mock(Payment.class);
        when(payment.getPgProvider()).thenReturn(pgProvider);
        AtomicInteger works = new AtomicInteger();

        assertThatCode(
                        () ->
                                assertThat(
                                                circuits.forPayment(payment)
                                                        .runIfPermitted(works::incrementAndGet))
                                        .isTrue())
                .doesNotThrowAnyException();

        assertThat(works).hasValue(1);
    }
}
