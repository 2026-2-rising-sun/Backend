package com.shoppinglive.payment;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shoppinglive.payment.client.PgStubServer;
import com.shoppinglive.payment.payment.dto.CreatePaymentRequest;
import com.shoppinglive.payment.payment.dto.SellerAmountRequest;
import com.shoppinglive.payment.payment.service.ApprovalService;
import com.shoppinglive.payment.payment.service.ApprovalService.ApproveCommand;
import com.shoppinglive.payment.payment.service.PaymentOutcomeService;
import com.shoppinglive.payment.payment.service.PaymentService;
import com.shoppinglive.payment.payment.service.UnknownPaymentPoller;
import com.shoppinglive.payment.refund.entity.Refund;
import com.shoppinglive.payment.refund.service.RefundIntakeService;
import com.shoppinglive.payment.refund.service.compensation.CompensationExecutor;
import com.shoppinglive.payment.refund.service.compensation.CompensationRetryJob;
import com.shoppinglive.payment.refund.service.user.UserRefundExecutor;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 실제 PostgreSQL과 운영 빈(서킷·토스 클라이언트·스케줄러 작업)을 띄우고 토스만 로컬 {@link PgStubServer}로 바꾼다. 스케줄러는 끄고 작업 메서드를
 * 직접 부른다. 두 테스트 클래스가 같은 컨텍스트·스키마를 쓴다.
 */
@SpringBootTest(
        properties = {"spring.profiles.active=test", "shoppinglive.outbox.relay.enabled=false"})
@Tag("postgres")
@EnabledIfEnvironmentVariable(named = "PAYMENT_TEST_POSTGRES_URL", matches = ".+")
abstract class PgCircuitPostgresTestSupport {
    static final String SCHEMA =
            "payment_pg_circuit_" + UUID.randomUUID().toString().replace("-", "");
    static final String BUYER = "5c2e8f1a-0000-4000-8000-6d4c0b9e7a13";
    static final long AMOUNT = 30000;
    static final PgStubServer PG = PgStubServer.start();

    /** MOCK_2(2차 PG) 자리의 로컬 PG. */
    static final PgStubServer PG2 = PgStubServer.start();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry p) {
        String url = System.getenv("PAYMENT_TEST_POSTGRES_URL");
        p.add(
                "spring.datasource.url",
                () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
        p.add("spring.datasource.username", () -> System.getenv("PAYMENT_TEST_POSTGRES_USER"));
        p.add("spring.datasource.password", () -> System.getenv("PAYMENT_TEST_POSTGRES_PASSWORD"));
        p.add("spring.datasource.hikari.maximum-pool-size", () -> 4);
        p.add("spring.flyway.schemas", () -> SCHEMA);
        p.add("payment.core-service-token", () -> "payment-pg-circuit-postgres-credential-32");
        p.add("spring.kafka.bootstrap-servers", () -> "localhost:1");
        p.add("payment.toss.base-url", PG::baseUrl);
        p.add("payment.toss.secret-key", () -> "test_sk_pg_circuit");
        p.add("payment.pg.mock2.base-url", PG2::baseUrl);
        p.add("payment.pg.mock2.secret-key", () -> "mock2_sk_pg_circuit");
    }

    @Autowired PaymentService payments;
    @Autowired ApprovalService approvals;
    @Autowired PaymentOutcomeService outcomes;
    @Autowired UnknownPaymentPoller poller;
    @Autowired UserRefundExecutor userRefunds;
    @Autowired CompensationExecutor compensations;
    @Autowired CompensationRetryJob compensationRetry;
    @Autowired RefundIntakeService intake;
    @Autowired CircuitBreakerRegistry registry;
    @Autowired JdbcTemplate jdbc;

    /** 서킷과 로컬 PG를 처음으로 돌리고, 같은 스키마의 앞 테스트가 남긴 행이 작업 대상이 되지 않게 한다. */
    @BeforeEach
    void resetCircuitAndRows() {
        registry.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
        PG.reset();
        PG2.reset();
        jdbc.update("UPDATE payment SET next_check_at = NULL WHERE status = 'UNKNOWN'");
        jdbc.update(
                "UPDATE refund SET next_attempt_at = NULL WHERE status IN ('PROCESSING', 'UNKNOWN')");
        jdbc.update("DELETE FROM pg_routing_block");
    }

    CircuitBreaker pgToss() {
        return registry.circuitBreaker("pgToss");
    }

    CircuitBreaker pgMock2() {
        return registry.circuitBreaker("pgMock2");
    }

    /** 결제를 MOCK_2로 정한다. 이후 호출은 저장된 PG로만 간다(PAY-ROUTE-03). */
    ApproveCommand onMock2(ApproveCommand c) {
        jdbc.update("UPDATE payment SET pg_provider = 'MOCK_2' WHERE order_ref = ?", c.orderRef());
        return c;
    }

    /** CLOSED에서 HALF_OPEN으로 바로 갈 수 없어 OPEN을 거친다. 대기 시간 대신 직접 전환한다. */
    void halfOpen() {
        pgToss().transitionToOpenState();
        pgToss().transitionToHalfOpenState();
    }

    /** HALF_OPEN 허용 수를 모두 받아 진행 중인 호출이 있는 것처럼 만든다. 받은 수를 돌려준다. */
    int takeAllHalfOpenPermits() {
        int permits = 0;
        while (pgToss().tryAcquirePermission()) {
            permits++;
        }
        return permits;
    }

    /** CREATED 결제(30000원)를 만들고 승인 요청을 돌려준다. */
    ApproveCommand newPayment() {
        String orderRef = "PC-" + UUID.randomUUID().toString().substring(0, 13);
        payments.create(
                new CreatePaymentRequest(
                        orderRef,
                        UUID.fromString(BUYER),
                        AMOUNT,
                        OffsetDateTime.now().plusMinutes(10),
                        List.of(
                                new SellerAmountRequest(
                                        orderRef + "-S1",
                                        UUID.randomUUID(),
                                        AMOUNT,
                                        new BigDecimal("0.1000")))));
        return new ApproveCommand(orderRef, BUYER, "tgen_" + orderRef, orderRef + "-1", AMOUNT);
    }

    long paymentId(String orderRef) {
        return jdbc.queryForObject(
                "SELECT id FROM payment WHERE order_ref = ?", Long.class, orderRef);
    }

    /** 결과 불명 결제. 다음 조회 시각과 조회 마감은 DB now() 기준 SQL 식이다. */
    ApproveCommand unknown(String nextCheckAt, String checkDeadlineAt) {
        ApproveCommand c = newPayment();
        approvals.start(c);
        jdbc.update(
                "UPDATE payment SET status = 'UNKNOWN', next_check_at = "
                        + nextCheckAt
                        + ", check_deadline_at = "
                        + checkDeadlineAt
                        + " WHERE order_ref = ?",
                c.orderRef());
        return c;
    }

    /** 지금 조회할 차례이고 마감은 30분 남은 결과 불명 결제. */
    ApproveCommand dueUnknown() {
        return unknown("now()", "now() + INTERVAL '30' MINUTE");
    }

    /** 승인된 결제. 실제 승인처럼 승인 호출 기록(CONFIRM)이 있고 토스 결제 키는 승인 요청의 키다. */
    ApproveCommand approved() {
        ApproveCommand c = newPayment();
        approvals.start(c);
        jdbc.update(
                "UPDATE payment SET status = 'APPROVED', partial_cancelable = true,"
                        + " pg_payment_key = ? WHERE order_ref = ?",
                c.paymentKey(),
                c.orderRef());
        return c;
    }

    /** 접수만 한 환불(PROCESSING). 실행은 테스트가 부른다. */
    Refund receive(ApproveCommand c, String purpose, long amount) {
        ObjectNode request =
                RefundPostgresTestSupport.request(c.orderRef(), paymentId(c.orderRef()), purpose);
        request.put("amount", amount);
        ObjectNode item = (ObjectNode) request.get("items").get(0);
        item.put("amount", amount);
        ((ObjectNode) item.get("orderItems").get(0)).put("amount", amount);
        try {
            return intake.receive(RefundPostgresTestSupport.copy(request)).orElseThrow();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    void makeDue(Refund refund) {
        jdbc.update(
                "UPDATE refund SET next_attempt_at = now() - INTERVAL '1' SECOND WHERE id = ?",
                refund.getId());
    }

    void makeNotDue(Refund refund) {
        jdbc.update(
                "UPDATE refund SET next_attempt_at = now() + INTERVAL '1' HOUR WHERE id = ?",
                refund.getId());
    }

    Map<String, Object> paymentRow(String orderRef) {
        return jdbc.queryForMap(
                "SELECT status, pg_order_id, pg_status, next_check_at, check_deadline_at, refunded_amount"
                        + " FROM payment WHERE order_ref = ?",
                orderRef);
    }

    Map<String, Object> refundRow(Refund refund) {
        return jdbc.queryForMap(
                "SELECT status, attempt_count, next_attempt_at, check_deadline_at, refunded_amount"
                        + " FROM refund WHERE id = ?",
                refund.getId());
    }

    /** "종류:결과" 목록, id 순. */
    List<String> pgCalls(String orderRef) {
        return jdbc.queryForList(
                "SELECT c.kind || ':' || c.outcome FROM pg_call c JOIN payment p ON p.id = c.payment_id"
                        + " WHERE p.order_ref = ? ORDER BY c.id",
                String.class,
                orderRef);
    }

    long pgCallCount() {
        return jdbc.queryForObject("SELECT count(*) FROM pg_call", Long.class);
    }
}
