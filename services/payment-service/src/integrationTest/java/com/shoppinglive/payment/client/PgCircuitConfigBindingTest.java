package com.shoppinglive.payment.client;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.Environment;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/** 서킷 정책 값이 application.yml에서 PG별 인스턴스로 바인딩됐는지 확인한다. 인스턴스 이름이 틀리면 기본값으로 조용히 동작한다. */
class PgCircuitConfigBindingTest extends PgCircuitTestSupport {
    @Autowired PgHealthProbeProperties probe;
    @Autowired Environment environment;

    @ParameterizedTest
    @ValueSource(strings = {"pgToss", "pgMock2"})
    @DisplayName("[PAY-CB-05] PG 서킷은 설정 묶음 pg의 값을 쓴다")
    void bindsPolicy(String instance) {
        CircuitBreakerConfig config = registry.circuitBreaker(instance).getCircuitBreakerConfig();

        assertThat(config.getSlidingWindowType()).isEqualTo(SlidingWindowType.COUNT_BASED);
        assertThat(config.getSlidingWindowSize()).isEqualTo(20);
        assertThat(config.getMinimumNumberOfCalls()).isEqualTo(10);
        assertThat(config.getFailureRateThreshold()).isEqualTo(50f);
        assertThat(config.getSlowCallDurationThreshold()).isEqualTo(Duration.ofSeconds(8));
        assertThat(config.getSlowCallRateThreshold()).isEqualTo(50f);
        assertThat(config.isAutomaticTransitionFromOpenToHalfOpenEnabled()).isTrue();
        assertThat(config.getPermittedNumberOfCallsInHalfOpenState()).isEqualTo(5);
        assertThat(config.getMaxWaitDurationInHalfOpenState()).isEqualTo(Duration.ofSeconds(30));
        assertThat(config.getRecordResultPredicate()).isInstanceOf(PgFailurePredicate.class);
    }

    @Test
    @DisplayName("[PAY-CB-05] 시험 조회 간격과 읽기 타임아웃은 3초이고 운영에서 켜져 있다")
    void bindsHealthProbe() throws Exception {
        assertThat(probe.interval()).isEqualTo(Duration.ofSeconds(3));
        assertThat(probe.readTimeout()).isEqualTo(Duration.ofSeconds(3));
        // 테스트 프로필만 끈다(application-test.yml). 운영 값은 main application.yml에서 읽는다
        PropertySource<?> main =
                new YamlPropertySourceLoader()
                        .load("main", new ClassPathResource("application.yml"))
                        .get(0);
        assertThat(main.getProperty("payment.pg.health-probe.enabled")).isEqualTo(true);
    }

    @Test
    @DisplayName("[PAY-CB-06] 서킷 헬스 인디케이터는 끈다. OPEN이 파드 DOWN으로 보이지 않게 한다")
    void healthIndicatorOff() {
        assertThat(
                        environment.getProperty(
                                "management.health.circuitbreakers.enabled", Boolean.class))
                .isFalse();
        assertThat(
                        environment.getProperty(
                                "resilience4j.circuitbreaker.configs.pg.register-health-indicator",
                                Boolean.class))
                .isFalse();
    }
}
