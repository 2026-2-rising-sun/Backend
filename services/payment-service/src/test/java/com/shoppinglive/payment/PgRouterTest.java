package com.shoppinglive.payment;

import static com.shoppinglive.payment.client.PgProvider.MOCK_2;
import static com.shoppinglive.payment.client.PgProvider.TOSS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shoppinglive.payment.client.PgCircuit;
import com.shoppinglive.payment.client.PgCircuits;
import com.shoppinglive.payment.client.PgClient;
import com.shoppinglive.payment.client.PgClients;
import com.shoppinglive.payment.client.PgProvider;
import com.shoppinglive.payment.routing.repository.PgRoutingBlockRepository;
import com.shoppinglive.payment.routing.service.PgRouter;
import com.shoppinglive.payment.routing.service.PgRoutingProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PgRouterTest {
    final CircuitBreaker toss = CircuitBreaker.ofDefaults("pgToss");
    final CircuitBreaker mock2 = CircuitBreaker.ofDefaults("pgMock2");
    final PgCircuits circuits =
            new PgCircuits(Map.of(TOSS, new PgCircuit(toss), MOCK_2, new PgCircuit(mock2)));
    final PgRoutingBlockRepository blocks = mock(PgRoutingBlockRepository.class);

    @BeforeEach
    void noBlocks() {
        when(blocks.findBlockedProviders()).thenReturn(Set.of());
    }

    PgRouter router(List<PgProvider> order, boolean mock2Configured) {
        PgClients clients =
                new PgClients(mock(PgClient.class), mock2Configured ? mock(PgClient.class) : null);
        return new PgRouter(new PgRoutingProperties(order), circuits, clients, blocks);
    }

    PgRouter router() {
        return router(List.of(TOSS, MOCK_2), true);
    }

    @Test
    @DisplayName("[PAY-ROUTE-01] 두 PG 모두 CLOSED이고 차단이 없으면 우선순위 첫 PG(TOSS)다")
    void picksFirstHealthyPg() {
        assertThat(router().pick()).contains(TOSS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPEN", "HALF_OPEN", "FORCED_OPEN"})
    @DisplayName("[PAY-ROUTE-01] 토스 서킷이 CLOSED가 아니면(OPEN·HALF_OPEN·FORCED_OPEN) 2순위 MOCK_2다")
    void skipsTossUnlessClosed(String state) {
        stateOf(toss, state);

        assertThat(router().pick()).contains(MOCK_2);
    }

    @Test
    @DisplayName("[PAY-ROUTE-01][PAY-ROUTE-05] 토스 차단 플래그가 켜지면 서킷이 CLOSED여도 MOCK_2다")
    void skipsBlockedPg() {
        when(blocks.findBlockedProviders()).thenReturn(Set.of(TOSS));

        assertThat(router().pick()).contains(MOCK_2);
    }

    @Test
    @DisplayName("[PAY-ROUTE-02] 토스 OPEN이고 MOCK_2가 차단이면 고를 PG가 없다")
    void noPgWhenBothUnavailable() {
        toss.transitionToOpenState();
        when(blocks.findBlockedProviders()).thenReturn(Set.of(MOCK_2));

        assertThat(router().pick()).isEmpty();
    }

    @Test
    @DisplayName("[PAY-ROUTE-02] MOCK_2 서킷이 HALF_OPEN이고 토스가 OPEN이면 고를 PG가 없다")
    void noPgWhenBothCircuitsNotClosed() {
        toss.transitionToOpenState();
        stateOf(mock2, "HALF_OPEN");

        assertThat(router().pick()).isEmpty();
    }

    @Test
    @DisplayName("[PAY-ROUTE-01] MOCK_2 설정이 없으면 후보가 아니다: 정상이면 TOSS, 토스가 OPEN이면 고를 PG가 없다")
    void unconfiguredMock2IsNeverPicked() {
        PgRouter router = router(List.of(TOSS, MOCK_2), false);
        assertThat(router.pick()).contains(TOSS);

        toss.transitionToOpenState();

        assertThat(router.pick()).isEmpty();
    }

    @Test
    @DisplayName("[PAY-ROUTE-01][PAY-CB-05] 우선순위는 설정 순서다(MOCK_2, TOSS면 MOCK_2 먼저)")
    void orderComesFromProperties() {
        assertThat(router(List.of(MOCK_2, TOSS), true).pick()).contains(MOCK_2);
        assertThat(router(List.of(TOSS), true).pick()).contains(TOSS);
    }

    @Test
    @DisplayName("[PAY-ROUTE-01][PAY-CB-05] 우선순위 설정이 없거나 비면 기동하지 않는다")
    void missingOrderFailsFast() {
        assertThatThrownBy(() -> new PgRoutingProperties(null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new PgRoutingProperties(List.of()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("[PAY-ROUTE-05] 차단 플래그는 고를 때마다 DB에서 읽는다(다른 인스턴스가 바꾼 값이 바로 적용)")
    void readsBlocksEveryPick() {
        PgRouter router = router();
        assertThat(router.pick()).contains(TOSS);

        when(blocks.findBlockedProviders()).thenReturn(Set.of(TOSS));
        assertThat(router.pick()).contains(MOCK_2);

        when(blocks.findBlockedProviders()).thenReturn(Set.of());
        assertThat(router.pick()).contains(TOSS);
    }

    /** CLOSED에서 HALF_OPEN으로 바로 갈 수 없어 OPEN을 거친다. */
    static void stateOf(CircuitBreaker circuit, String state) {
        Map<String, Consumer<CircuitBreaker>> transitions =
                Map.of(
                        "OPEN", CircuitBreaker::transitionToOpenState,
                        "HALF_OPEN",
                                c -> {
                                    c.transitionToOpenState();
                                    c.transitionToHalfOpenState();
                                },
                        "FORCED_OPEN", CircuitBreaker::transitionToForcedOpenState);
        transitions.get(state).accept(circuit);
    }
}
