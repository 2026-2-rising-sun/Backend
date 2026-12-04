package com.shoppinglive.payment.client.toss;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class Mock2TimeoutConfigurationTest {
    private final ApplicationContextRunner context =
            new ApplicationContextRunner()
                    .withUserConfiguration(TossClientConfiguration.class)
                    // 운영에서는 resilience4j 자동 설정이 만든다
                    .withBean(CircuitBreakerRegistry.class, CircuitBreakerRegistry::ofDefaults)
                    .withPropertyValues(
                            "payment.toss.base-url=http://localhost:1",
                            "payment.toss.secret-key=toss-test",
                            "payment.toss.connect-timeout=3s",
                            "payment.toss.read-timeout=60s",
                            "payment.pg.mock2.base-url=http://localhost:2",
                            "payment.pg.mock2.secret-key=mock-test");

    @Test
    @DisplayName("[PAY-ROUTE-03] MOCK_2 타임아웃이 토스와 같으면 기동한다")
    void equalTimeoutsAllowed() {
        context.withPropertyValues(
                        "payment.pg.mock2.connect-timeout=3s", "payment.pg.mock2.read-timeout=60s")
                .run(c -> assertThat(c).hasNotFailed());
    }

    @Test
    @DisplayName("[PAY-ROUTE-03] MOCK_2 연결 타임아웃이 토스보다 길면 기동을 거부한다")
    void longerConnectTimeoutRejected() {
        context.withPropertyValues(
                        "payment.pg.mock2.connect-timeout=4s", "payment.pg.mock2.read-timeout=60s")
                .run(
                        c ->
                                assertThat(c)
                                        .hasFailed()
                                        .getFailure()
                                        .hasRootCauseMessage("MOCK_2 타임아웃은 토스보다 길 수 없습니다"));
    }

    @Test
    @DisplayName("[PAY-ROUTE-03] MOCK_2 읽기 타임아웃이 토스보다 길면 기동을 거부한다")
    void longerReadTimeoutRejected() {
        context.withPropertyValues(
                        "payment.pg.mock2.connect-timeout=3s", "payment.pg.mock2.read-timeout=61s")
                .run(
                        c ->
                                assertThat(c)
                                        .hasFailed()
                                        .getFailure()
                                        .hasRootCauseMessage("MOCK_2 타임아웃은 토스보다 길 수 없습니다"));
    }
}
