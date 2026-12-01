package com.shoppinglive.payment.client;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * HALF_OPEN 시험 조회(PAY-CB-04). 스케줄은 켜되 간격을 길게 두어 테스트가 직접 부른다. 읽기 타임아웃은 테스트에서만 짧게 줄인다(운영 3초는
 * PgCircuitConfigBindingTest).
 */
@TestPropertySource(
        properties = {
            "payment.pg.health-probe.enabled=true",
            "payment.pg.health-probe.interval=1h",
            "payment.pg.health-probe.read-timeout=300ms"
        })
class PgHealthProbeTest extends PgCircuitTestSupport {
    static final String NOT_FOUND =
            "{\"code\":\"NOT_FOUND_PAYMENT\",\"message\":\"존재하지 않는 결제 정보 입니다.\"}";

    @Autowired PgHealthProbe probe;

    @Test
    @DisplayName("[PAY-CB-04] CLOSED·OPEN에서는 시험 조회를 보내지 않는다")
    void onlyInHalfOpen() {
        probe.probe();
        pgToss().transitionToOpenState();
        probe.probe();

        assertThat(PG.requests()).isEmpty();
    }

    @Test
    @DisplayName("[PAY-CB-04] HALF_OPEN이면 없는 결제를 서킷을 거쳐 조회하고 404를 성공으로 센다")
    void halfOpenProbeCountsNotFoundAsSuccess() {
        halfOpen();
        PG.respond(404, NOT_FOUND);

        probe.probe();

        assertThat(PG.requests()).hasSize(1);
        assertThat(PG.requests().get(0)).startsWith(PAYMENTS).isNotEqualTo(PAYMENTS);
        assertThat(pgToss().getMetrics().getNumberOfSuccessfulCalls()).isEqualTo(1);
    }

    @Test
    @DisplayName("[PAY-CB-04] 시험 조회는 PG마다 따로다. pgMock2만 HALF_OPEN이면 MOCK_2에만 보낸다")
    void probesEachPgByItsOwnCircuit() {
        var mock2 = registry.circuitBreaker("pgMock2");
        mock2.transitionToOpenState();
        mock2.transitionToHalfOpenState();
        PG2.respond(404, NOT_FOUND);

        probe.probe();

        assertThat(PG.requests()).isEmpty();
        assertThat(PG2.requests()).hasSize(1);
        assertThat(mock2.getMetrics().getNumberOfSuccessfulCalls()).isEqualTo(1);
    }

    @Test
    @DisplayName("[PAY-CB-04] 호출이 없어도 시험 조회 5건이 성공하면 CLOSED로 돌아온다")
    void probesCloseCircuit() {
        halfOpen();
        PG.respond(404, NOT_FOUND);

        for (int i = 0; i < 5; i++) {
            probe.probe();
        }

        assertThat(pgToss().getState()).isEqualTo(State.CLOSED);
        assertThat(PG.requests()).hasSize(5);
    }

    @Test
    @DisplayName("[PAY-CB-04] 시험 조회는 전용 읽기 타임아웃에서 끊고 실패로 센다")
    void probeUsesShortReadTimeout() {
        halfOpen();
        PG.hold();

        probe.probe();

        PG.release();
        assertThat(pgToss().getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
    }

    @Test
    @DisplayName("[PAY-CB-04] HALF_OPEN 허용 수를 실제 호출이 모두 쓰고 있으면 시험 조회도 보내지 않는다")
    void probeRespectsHalfOpenPermits() {
        halfOpen();
        int permits = 0;
        while (pgToss().tryAcquirePermission()) {
            permits++;
        }

        probe.probe();

        assertThat(permits).isEqualTo(5);
        assertThat(PG.requests()).isEmpty();
    }
}
