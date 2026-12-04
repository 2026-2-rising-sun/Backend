package com.shoppinglive.payment.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.payment.client.toss.TossResult;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 운영 Spring 컨텍스트의 서킷 레지스트리와 실제 토스 클라이언트 빈이 PG별 서킷에 연결됐는지 확인한다. */
class PgCircuitWiringTest extends PgCircuitTestSupport {

    static Stream<Arguments> instanceRows() {
        return Stream.of("pgToss", "pgMock2")
                .flatMap(
                        name ->
                                PgFailurePredicateTest.table()
                                        .map(
                                                row ->
                                                        Arguments.of(
                                                                name,
                                                                row.get()[0],
                                                                row.get()[1],
                                                                row.get()[2])));
    }

    @Test
    @DisplayName("[PAY-CB-01] 서킷은 PG마다 하나씩, pgToss와 pgMock2만 있다. 이름 오타로 기본 설정 서킷이 생기지 않는다")
    void onlyConfiguredInstancesExist() {
        assertThat(registry.getAllCircuitBreakers().stream().map(CircuitBreaker::getName))
                .containsExactlyInAnyOrder("pgToss", "pgMock2");
    }

    @ParameterizedTest(name = "{0}: {1} → 실패 {3}")
    @MethodSource("instanceRows")
    @DisplayName("[PAY-CB-01] 운영 빈 서킷의 recordResult가 판정표대로 실패를 센다")
    void productionPredicateFollowsTable(
            String instance, String row, TossResult result, boolean failure) {
        assertThat(
                        registry.circuitBreaker(instance)
                                .getCircuitBreakerConfig()
                                .getRecordResultPredicate()
                                .test(result))
                .as(row)
                .isEqualTo(failure);
    }

    @ParameterizedTest
    @ValueSource(strings = {"pgToss", "pgMock2"})
    @DisplayName("[PAY-CB-05] OPEN 대기 시간은 30초에서 2배씩 늘고 5분을 넘지 않는다")
    void waitInOpenGrowsExponentially(String instance) {
        var wait = registry.circuitBreaker(instance).getCircuitBreakerConfig();

        assertThat(wait.getWaitIntervalFunctionInOpenState().apply(1))
                .isEqualTo(Duration.ofSeconds(30).toMillis());
        assertThat(wait.getWaitIntervalFunctionInOpenState().apply(2))
                .isEqualTo(Duration.ofSeconds(60).toMillis());
        assertThat(wait.getWaitIntervalFunctionInOpenState().apply(10))
                .isEqualTo(Duration.ofMinutes(5).toMillis());
    }

    @Test
    @DisplayName(
            "[PAY-CB-01][PAY-CB-02] 실제 클라이언트 빈으로 503을 10번 받으면 pgToss가 OPEN이 되고, 이후 호출은 HTTP 없이 NotSent다")
    void tenServiceUnavailableOpensPgToss() {
        for (int i = 0; i < 10; i++) {
            assertThat(toss.getPayment("pk-" + i)).isInstanceOf(TossResult.Unknown.class);
        }

        assertThat(registry.circuitBreaker("pgToss").getState())
                .isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(registry.circuitBreaker("pgMock2").getState())
                .isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(PG.requests()).hasSize(10);

        assertThat(toss.confirm("pk-a", "pg-order-a", 1000, "confirm-pg-order-a"))
                .isEqualTo(new TossResult.NotSent("PG 서킷 열림"));
        assertThat(toss.getPayment("pk-a")).isEqualTo(new TossResult.NotSent("PG 서킷 열림"));
        assertThat(toss.cancel("pk-a", "사유", "cancel-pg-order-a"))
                .isEqualTo(new TossResult.NotSent("PG 서킷 열림"));
        assertThat(toss.cancel("pk-a", "사유", "refund-1", 500L))
                .isEqualTo(new TossResult.NotSent("PG 서킷 열림"));
        assertThat(PG.requests()).as("OPEN 뒤 HTTP 0건").hasSize(10);
    }
}
