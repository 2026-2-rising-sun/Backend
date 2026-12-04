package com.shoppinglive.payment.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.payment.client.toss.TossPaymentsClient;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 서킷 지표가 운영 노출 경로(observability 프로필의 관리 포트 /actuator/prometheus)에 나오고, 상태 전이를 로그로 남기는지 확인한다. */
@AutoConfigureObservability
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.profiles.active=test,observability",
            "spring.datasource.url=jdbc:h2:mem:payment_pg_circuit_metrics;MODE=PostgreSQL",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.flyway.enabled=false",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "spring.kafka.bootstrap-servers=localhost:1",
            "shoppinglive.outbox.relay.enabled=false",
            "payment.core-service-token=payment-pg-circuit-metrics-credential-32",
            "payment.toss.secret-key=test_sk_pg_circuit"
        })
@ExtendWith(OutputCaptureExtension.class)
class PgCircuitMetricsTest {
    static final PgStubServer PG = PgStubServer.start();
    static final int MANAGEMENT = availablePort();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry p) {
        p.add("payment.toss.base-url", PG::baseUrl);
        p.add("management.server.port", () -> MANAGEMENT);
    }

    static int availablePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired CircuitBreakerRegistry registry;
    @Autowired TossPaymentsClient toss;

    @BeforeEach
    void reset() {
        registry.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
        PG.reset();
    }

    HttpResponse<String> management(String path) throws Exception {
        return HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + MANAGEMENT + path))
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @DisplayName("[PAY-CB-06] PG별 서킷 상태·차단 수 지표가 관리 포트 /actuator/prometheus에 나온다")
    void exposesCircuitMetrics() throws Exception {
        registry.circuitBreaker("pgToss").transitionToOpenState();
        toss.getPayment("pk-blocked");

        HttpResponse<String> metrics = management("/actuator/prometheus");

        assertThat(metrics.statusCode()).isEqualTo(200);
        assertThat(metrics.body().lines())
                .anyMatch(
                        line ->
                                line.startsWith("resilience4j_circuitbreaker_state{")
                                        && line.contains("name=\"pgToss\"")
                                        && line.contains("state=\"open\"")
                                        && line.endsWith(" 1.0"))
                .anyMatch(
                        line ->
                                line.startsWith("resilience4j_circuitbreaker_state{")
                                        && line.contains("name=\"pgMock2\"")
                                        && line.contains("state=\"closed\"")
                                        && line.endsWith(" 1.0"))
                .anyMatch(line -> pgTossMetric(line, "resilience4j_circuitbreaker_failure_rate{"))
                .anyMatch(line -> pgTossMetric(line, "resilience4j_circuitbreaker_slow_call_rate{"))
                .anyMatch(
                        line ->
                                pgTossMetric(
                                        line, "resilience4j_circuitbreaker_calls_seconds_count{"))
                .anyMatch(
                        line ->
                                line.startsWith(
                                                "resilience4j_circuitbreaker_not_permitted_calls_total{")
                                        && line.contains("name=\"pgToss\"")
                                        && line.endsWith(" 1.0"));
    }

    static boolean pgTossMetric(String line, String prefix) {
        return line.startsWith(prefix) && line.contains("name=\"pgToss\"");
    }

    @Test
    @DisplayName("[PAY-CB-06] pgToss가 OPEN이어도 파드 프로브(liveness·readiness)는 UP이다(헬스 인디케이터를 켜지 않음)")
    void probesStayUpWhileOpen() throws Exception {
        registry.circuitBreaker("pgToss").transitionToOpenState();

        for (String probe :
                new String[] {"/actuator/health/liveness", "/actuator/health/readiness"}) {
            HttpResponse<String> health = management(probe);

            assertThat(health.statusCode()).as(probe).isEqualTo(200);
            assertThat(health.body()).as(probe).contains("\"UP\"");
        }
    }

    @Test
    @DisplayName("[PAY-CB-06] 상태 전이마다 서킷 이름과 이전·다음 상태를 로그로 남긴다")
    void logsStateTransitions(CapturedOutput output) {
        registry.circuitBreaker("pgToss").transitionToOpenState();
        registry.circuitBreaker("pgToss").transitionToHalfOpenState();

        assertThat(output.getAll())
                .contains("PG 서킷 상태 전이: name=pgToss, from=CLOSED, to=OPEN")
                .contains("PG 서킷 상태 전이: name=pgToss, from=OPEN, to=HALF_OPEN");
    }
}
