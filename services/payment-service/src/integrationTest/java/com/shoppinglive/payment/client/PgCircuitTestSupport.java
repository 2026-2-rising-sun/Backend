package com.shoppinglive.payment.client;

import com.shoppinglive.payment.client.toss.TossPaymentsClient;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 운영 빈(서킷 레지스트리·토스 클라이언트)을 그대로 띄우고 토스 주소만 로컬 {@link PgStubServer}로 바꾼다(H2). 서킷 상태는 테스트마다 처음으로 되돌린다.
 */
@SpringBootTest(
        properties = {
            "spring.profiles.active=test",
            "spring.datasource.url=jdbc:h2:mem:payment_pg_circuit;MODE=PostgreSQL",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.flyway.enabled=false",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "spring.kafka.bootstrap-servers=localhost:1",
            "shoppinglive.outbox.relay.enabled=false",
            "payment.core-service-token=payment-pg-circuit-test-credential-32",
            "payment.toss.secret-key=test_sk_pg_circuit",
            "payment.pg.mock2.secret-key=mock2_sk_pg_circuit"
        })
abstract class PgCircuitTestSupport {
    static final PgStubServer PG = PgStubServer.start();

    /** MOCK_2(2차 PG) 자리의 로컬 PG. */
    static final PgStubServer PG2 = PgStubServer.start();

    static final String PAYMENTS = "GET /v1/payments/";

    @DynamicPropertySource
    static void pg(DynamicPropertyRegistry p) {
        p.add("payment.toss.base-url", PG::baseUrl);
        p.add("payment.pg.mock2.base-url", PG2::baseUrl);
    }

    @Autowired CircuitBreakerRegistry registry;

    // MOCK_2 클라이언트도 같은 클래스라 토스 빈을 이름으로 고른다
    @Autowired
    @Qualifier("tossPaymentsClient")
    TossPaymentsClient toss;

    @BeforeEach
    void resetCircuits() {
        registry.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
        PG.reset();
        PG2.reset();
    }

    CircuitBreaker pgToss() {
        return registry.circuitBreaker("pgToss");
    }

    /** CLOSED에서 HALF_OPEN으로 바로 갈 수 없어 OPEN을 거친다. 대기 시간 대신 직접 전환한다. */
    void halfOpen() {
        pgToss().transitionToOpenState();
        pgToss().transitionToHalfOpenState();
    }

    static String done(String paymentKey) {
        return """
                {"paymentKey":"%s","orderId":"pg-order","status":"DONE","totalAmount":1000}
                """
                .formatted(paymentKey);
    }
}
