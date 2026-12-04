package com.shoppinglive.payment.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.payment.client.toss.TossResult;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** PG마다 서킷이 따로라 한 PG의 장애가 다른 PG의 호출을 막지 않는다(PAY-CB-01). 실제 PG 클라이언트 빈 두 개로 양방향을 본다. */
class PgCircuitSeparationTest extends PgCircuitTestSupport {
    @Autowired PgClients clients;

    PgClient mock2() {
        return clients.forProvider(PgProvider.MOCK_2);
    }

    @Test
    @DisplayName("[PAY-CB-01] MOCK_2가 503을 10번 받으면 pgMock2만 OPEN이고 pgToss는 CLOSED, 토스 호출은 그대로 나간다")
    void mock2FailureOpensOnlyPgMock2() {
        for (int i = 0; i < 10; i++) {
            mock2().getPayment("pk-" + i);
        }

        assertThat(registry.circuitBreaker("pgMock2").getState()).isEqualTo(State.OPEN);
        assertThat(pgToss().getState()).isEqualTo(State.CLOSED);
        assertThat(PG.requests()).isEmpty();
        assertThat(mock2().getPayment("pk-a")).isEqualTo(new TossResult.NotSent("PG 서킷 열림"));
        assertThat(PG2.requests()).hasSize(10);

        PG.respond(200, done("pk-toss"));
        assertThat(clients.forProvider(PgProvider.TOSS).getPayment("pk-toss"))
                .isInstanceOf(TossResult.Success.class);
        assertThat(PG.requests()).hasSize(1);
    }

    @Test
    @DisplayName("[PAY-CB-01] 토스가 503을 10번 받으면 pgToss만 OPEN이고 pgMock2는 CLOSED, MOCK_2 호출은 그대로 나간다")
    void tossFailureOpensOnlyPgToss() {
        for (int i = 0; i < 10; i++) {
            clients.forProvider(PgProvider.TOSS).getPayment("pk-" + i);
        }

        assertThat(pgToss().getState()).isEqualTo(State.OPEN);
        assertThat(registry.circuitBreaker("pgMock2").getState()).isEqualTo(State.CLOSED);
        assertThat(PG2.requests()).isEmpty();

        PG2.respond(200, done("pk-mock2"));
        assertThat(mock2().getPayment("pk-mock2")).isInstanceOf(TossResult.Success.class);
        assertThat(PG2.requests()).hasSize(1);
        assertThat(PG.requests()).hasSize(10);
    }
}
