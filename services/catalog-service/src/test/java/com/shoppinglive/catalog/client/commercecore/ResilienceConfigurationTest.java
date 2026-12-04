package com.shoppinglive.catalog.client.commercecore;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.functions.Either;
import io.github.resilience4j.retry.RetryRegistry;
import io.github.resilience4j.springboot3.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration;
import io.github.resilience4j.springboot3.retry.autoconfigure.RetryAutoConfiguration;
import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

class ResilienceConfigurationTest {
    @Test
    @DisplayName("판매정보 호출의 서킷과 재시도에 현재 설정값이 바인딩된다")
    void bindsSalesResilienceConfiguration() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(
                        AutoConfigurations.of(
                                CircuitBreakerAutoConfiguration.class,
                                RetryAutoConfiguration.class))
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            var circuit =
                                    context.getBean(CircuitBreakerRegistry.class)
                                            .circuitBreaker(HttpSalesInfoClient.RESILIENCE_INSTANCE)
                                            .getCircuitBreakerConfig();
                            assertThat(circuit.getSlidingWindowType())
                                    .isEqualTo(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED);
                            assertThat(circuit.getSlidingWindowSize()).isEqualTo(20);
                            assertThat(circuit.getMinimumNumberOfCalls()).isEqualTo(10);
                            assertThat(circuit.getFailureRateThreshold()).isEqualTo(50);
                            assertThat(circuit.getSlowCallRateThreshold()).isEqualTo(50);
                            assertThat(circuit.getSlowCallDurationThreshold())
                                    .isEqualTo(Duration.ofSeconds(2));
                            assertThat(circuit.getWaitIntervalFunctionInOpenState().apply(1))
                                    .isEqualTo(10000L);
                            assertThat(circuit.getPermittedNumberOfCallsInHalfOpenState())
                                    .isEqualTo(5);
                            assertThat(circuit.isAutomaticTransitionFromOpenToHalfOpenEnabled())
                                    .isTrue();
                            var retry =
                                    context.getBean(RetryRegistry.class)
                                            .retry(HttpSalesInfoClient.RESILIENCE_INSTANCE)
                                            .getRetryConfig();
                            assertThat(retry.getMaxAttempts()).isEqualTo(2);
                            assertThat(
                                            retry.getIntervalBiFunction()
                                                    .apply(1, Either.left(new IOException())))
                                    .isEqualTo(200L);
                            assertThat(
                                            retry.getIntervalBiFunction()
                                                    .apply(2, Either.left(new IOException())))
                                    .isEqualTo(200L);
                            assertThat(retry.getExceptionPredicate().test(new IOException()))
                                    .isTrue();
                            assertThat(
                                            retry.getExceptionPredicate()
                                                    .test(
                                                            new HttpServerErrorException(
                                                                    HttpStatus
                                                                            .INTERNAL_SERVER_ERROR)))
                                    .isTrue();
                            assertThat(
                                            retry.getExceptionPredicate()
                                                    .test(new ResourceAccessException("연결 실패")))
                                    .isTrue();
                            assertThat(
                                            retry.getExceptionPredicate()
                                                    .test(new IllegalArgumentException()))
                                    .isFalse();
                        });
    }
}
