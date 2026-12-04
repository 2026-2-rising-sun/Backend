package com.shoppinglive.payment;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import com.jayway.jsonpath.JsonPath;
import com.shoppinglive.payment.refund.entity.Refund;
import com.shoppinglive.payment.refund.service.RefundIntakeService;
import com.shoppinglive.payment.refund.service.user.UserRefundExecutor;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.StateTransition;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * PG 장애 대응 시나리오(#400). 실제 PostgreSQL·운영 빈 배선·실제 서킷 레지스트리·실제 스케줄러(조회기·환불 재처리·시험 조회)를 띄우고, 토스와
 * MOCK_2만 인프로세스 WireMock으로 바꾼다. 서킷은 실제 호출 실패로 열고, 대기 시간 같은 시간 값만 줄여 상태 전이를 기한 있는 폴링으로 기다린다.
 *
 * <p>PG 호출 수는 URL(confirm, cancel)별로 센다. 시험 조회·결과 불명 조회(GET)는 세지 않는다. 스케줄러가 계속 돌아 다른 클래스에 영향을 주지 않게
 * 컨텍스트를 클래스가 끝나면 버린다.
 */
@SpringBootTest(
        properties = {
            "spring.profiles.active=test",
            "shoppinglive.outbox.relay.enabled=false",
            "payment.core-service-token=" + PgFailoverScenarioPostgresTest.TOKEN,
            // 운영처럼 스케줄러를 켜고 주기만 줄인다. 정체 정리·만료는 이 시나리오 밖이라 사실상 끈다
            "payment.recovery.enabled=true",
            "payment.recovery.poll-interval=100ms",
            "payment.recovery.sweep-interval=1h",
            "payment.expiry.interval=1h",
            "payment.refunds.compensation.poll-interval=100ms",
            "payment.pg.health-probe.enabled=true",
            "payment.pg.health-probe.interval=100ms",
            "payment.pg.health-probe.read-timeout=1s",
            // 창·최소 호출 수·실패율은 운영 값 그대로 둔다. 대기는 2~4단계(로컬 약 1초)가 부하에서도 OPEN 안에 끝날 만큼만 줄인다
            "resilience4j.circuitbreaker.configs.pg.wait-duration-in-open-state=10s",
            "resilience4j.circuitbreaker.configs.pg.max-wait-duration-in-half-open-state=10s"
        })
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Tag("postgres")
@EnabledIfEnvironmentVariable(named = "PAYMENT_TEST_POSTGRES_URL", matches = ".+")
class PgFailoverScenarioPostgresTest {
    static final String TOKEN = "payment-pg-failover-scenario-credential-32";
    static final String SCHEMA =
            "payment_pg_failover_" + UUID.randomUUID().toString().replace("-", "");
    static final String BUYER = "5c2e8f1a-0000-4000-8000-6d4c0b9e7a13";
    static final long AMOUNT = 30000;
    static final long REFUND = 4000;
    static final String CONFIRM = "/v1/payments/confirm";
    static final String CANCEL = "/v1/payments/[^/]+/cancel";

    static final WireMockServer TOSS = pgServer();
    static final WireMockServer MOCK2 = pgServer();

    /** 토스 서킷의 상태 전이 기록. 리스너는 컨텍스트당 한 번만 붙인다. */
    static final List<StateTransition> TRANSITIONS = new CopyOnWriteArrayList<>();

    static volatile boolean listening;

    static {
        TOSS.start();
        MOCK2.start();
    }

    /** JDK HttpClient의 h2c 업그레이드 요청을 받지 않게 평문 HTTP/2를 끈다. 운영 PG는 TLS라 이 경로가 없다. */
    static WireMockServer pgServer() {
        return new WireMockServer(
                WireMockConfiguration.wireMockConfig().dynamicPort().http2PlainDisabled(true));
    }

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry p) {
        String url = System.getenv("PAYMENT_TEST_POSTGRES_URL");
        p.add(
                "spring.datasource.url",
                () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA);
        p.add("spring.datasource.username", () -> System.getenv("PAYMENT_TEST_POSTGRES_USER"));
        p.add("spring.datasource.password", () -> System.getenv("PAYMENT_TEST_POSTGRES_PASSWORD"));
        p.add("spring.flyway.schemas", () -> SCHEMA);
        p.add("spring.kafka.bootstrap-servers", () -> "localhost:1");
        p.add("payment.toss.base-url", TOSS::baseUrl);
        p.add("payment.toss.secret-key", () -> "test_sk_pg_failover");
        p.add("payment.pg.mock2.base-url", MOCK2::baseUrl);
        p.add("payment.pg.mock2.secret-key", () -> "mock2_sk_pg_failover");
    }

    @AfterAll
    static void stopPgs() {
        TOSS.stop();
        MOCK2.stop();
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired CircuitBreakerRegistry registry;
    @Autowired RefundIntakeService intake;

    /** 스케줄러가 재처리 주기를 실제로 돌렸는지 세려고 운영 빈을 감싼다. 동작은 그대로다. */
    @MockitoSpyBean UserRefundExecutor userRefunds;

    /** 결제 하나와 그 결제창의 승인 요청 값. */
    record Order(String orderRef, String paymentKey, String pgOrderId) {}

    @BeforeEach
    void resetCircuitsAndPgs() {
        if (!listening) {
            pgToss().getEventPublisher()
                    .onStateTransition(e -> TRANSITIONS.add(e.getStateTransition()));
            listening = true;
        }
        quiesce();
        TRANSITIONS.clear();
        jdbc.update("DELETE FROM pg_routing_block");
        for (WireMockServer pg : List.of(TOSS, MOCK2)) {
            pg.resetAll();
            // 시험 조회와 결과 불명 조회의 기본 응답: 없는 결제(404는 PG가 응답한 것이라 서킷에는 성공)
            pg.stubFor(
                    get(urlMatching("/v1/payments/[^/]+"))
                            .atPriority(10)
                            .willReturn(
                                    aResponse()
                                            .withStatus(404)
                                            .withHeader("Content-Type", "application/json")
                                            .withBody(
                                                    "{\"code\":\"NOT_FOUND_PAYMENT\",\"message\":\"없음\"}")));
        }
    }

    @AfterEach
    void quiesceAfter() {
        quiesce();
    }

    /**
     * 살아 있는 스케줄러가 앞 테스트의 행을 집지 않게 먼저 DB의 작업 대상을 비우고, 서킷을 CLOSED로 되돌린다. resilience4j 2.4.0의 {@code
     * reset()}은 OPEN·HALF_OPEN의 자동 전이 예약을 취소하지 않아 앞 테스트의 대기 타이머가 다음 테스트에서 전이를 일으키므로, CLOSED가 아니면 전이
     * 훅(예약 취소)을 거친 뒤 reset한다.
     */
    void quiesce() {
        jdbc.update("UPDATE payment SET next_check_at = NULL WHERE status = 'UNKNOWN'");
        jdbc.update(
                "UPDATE refund SET next_attempt_at = NULL WHERE status IN ('PROCESSING', 'UNKNOWN')");
        for (CircuitBreaker circuit : registry.getAllCircuitBreakers()) {
            if (circuit.getState() != State.CLOSED) {
                circuit.transitionToClosedState();
            }
            circuit.reset();
        }
    }

    @Test
    @DisplayName(
            "[PAY-CB-02][PAY-CB-03][PAY-CB-04][PAY-CB-07][PAY-ROUTE-01][PAY-ROUTE-03][PAY-ROUTE-06][LED-06] 토스 장애: 실제 실패로 OPEN → 막힌 승인 503·결제창 재오픈은 MOCK_2 → 환불은 시도 수를 잃지 않고 대기 → 회복(HALF_OPEN 시험 조회 → CLOSED) 뒤 토스로 환불, 새 결제는 토스")
    void tossOutageFailsOverToMock2AndRecovers() throws Exception {
        // 1. P1을 토스로 승인한다. P2는 장애 전에 토스로 정해 둔다
        Order p1 = create("TOSS");
        Order p2 = create("TOSS");
        stubConfirm(TOSS, p1);
        approve(p1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));
        assertThat(paymentRow(p1))
                .containsEntry("status", "APPROVED")
                .containsEntry("pg_provider", "TOSS");
        assertThat(custodyPgs(p1)).containsExactly("TOSS");

        // 2. 토스 전체를 503으로 만들고 실제 승인 실패를 쌓아 서킷을 연다(5건 × 같은 멱등 키 재시도 = 10건, 실패율 100%)
        StubMapping outage =
                TOSS.stubFor(
                        any(anyUrl())
                                .atPriority(1)
                                .willReturn(
                                        aResponse()
                                                .withStatus(503)
                                                .withHeader("Content-Type", "application/json")
                                                .withBody(
                                                        "{\"code\":\"FAILED_INTERNAL_SYSTEM_PROCESSING\",\"message\":\"장애\"}")));
        List<Order> failed = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Order o = create("TOSS");
            approve(o)
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.data.status").value("PENDING"));
            failed.add(o);
        }
        await().atMost(Duration.ofSeconds(5)).until(() -> pgToss().getState() == State.OPEN);
        int tossConfirms = count(TOSS, CONFIRM);
        int tossCancels = count(TOSS, CANCEL);
        // P1 성공 1 + 실패 9건으로 최소 호출 수 10을 채워 열린다. 다섯째 승인의 재시도는 보내지 않는다
        assertThat(tossConfirms).isEqualTo(1 + 9);
        assertThat(tossCancels).isZero();
        // 나머지 결과 불명 결제의 조회(첫 조회 10초)가 HALF_OPEN 허용 수를 채우면 시험 조회가 끼지 못하므로 이 시나리오 동안 미룬다
        for (Order o : failed.subList(1, failed.size())) {
            jdbc.update(
                    "UPDATE payment SET next_check_at = now() + INTERVAL '1' HOUR WHERE order_ref = ?",
                    o.orderRef());
        }
        // 결과 불명 조회 마감이 장애 중에 지난 결제(마지막 조회는 아직 하지 않았다)
        Order lapsed = failed.get(0);
        jdbc.update(
                "UPDATE payment SET next_check_at = now() - INTERVAL '2' SECOND,"
                        + " check_deadline_at = now() - INTERVAL '1' SECOND WHERE order_ref = ?",
                lapsed.orderRef());

        // 3. 토스로 인증한 P2의 승인은 보내지 않고 503, 결제창을 비운 CREATED. 결제창을 다시 열면 MOCK_2로 승인한다
        approve(p2)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("PG_UNAVAILABLE"));
        query(p2)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CREATED"))
                .andExpect(jsonPath("$.data.pgOrderId").doesNotExist());
        String reopened =
                checkout(p2)
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.data.pgProvider").value("MOCK_2"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        Order p2Mock2 =
                new Order(
                        p2.orderRef(),
                        p2.paymentKey() + "-m2",
                        JsonPath.read(reopened, "$.data.pgOrderId"));
        assertThat(p2Mock2.pgOrderId()).isEqualTo(p2.orderRef() + "-2");
        stubConfirm(MOCK2, p2Mock2);
        approve(p2Mock2)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));
        assertThat(count(MOCK2, CONFIRM)).isEqualTo(1);
        assertThat(paymentRow(p2Mock2))
                .containsEntry("status", "APPROVED")
                .containsEntry("pg_provider", "MOCK_2");
        assertThat(custodyPgs(p2Mock2)).containsExactly("MOCK_2");

        // 4. P1 환불 요청: 접수 직후 실행과 재처리 주기 모두 건너뛰고 시도 수·일정을 그대로 둔다
        Refund refund = receive(p1, UUID.randomUUID().toString());
        intake.execute(refund);
        jdbc.update(
                "UPDATE refund SET next_attempt_at = now() - INTERVAL '1' SECOND WHERE id = ?",
                refund.getId());
        Map<String, Object> waiting = refundRow(refund);
        long cycles = retryDueCalls();
        await().atMost(Duration.ofSeconds(3)).until(() -> retryDueCalls() >= cycles + 2);
        assertThat(refundRow(refund)).isEqualTo(waiting).containsEntry("attempt_count", 0);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT next_attempt_at <= now() FROM refund WHERE id = ?",
                                Boolean.class,
                                refund.getId()))
                .as("재처리 대상인 채로 건너뛰었다")
                .isTrue();
        assertThat(count(TOSS, CONFIRM)).isEqualTo(tossConfirms);
        assertThat(count(TOSS, CANCEL)).isEqualTo(tossCancels);
        assertThat(count(MOCK2, CANCEL)).isZero();
        assertThat(pgToss().getState()).as("2~4단계는 OPEN 안에서 끝나야 한다").isEqualTo(State.OPEN);
        assertThat(TRANSITIONS).extracting(Enum::name).containsExactly("CLOSED_TO_OPEN");

        // 5. 장애를 지우면 대기 뒤 HALF_OPEN 시험 조회로 CLOSED가 되고, P1 환불은 토스 취소 1건으로 끝난다
        stubCancel(TOSS, p1, refund.getRefundRequestId());
        stubQuery(TOSS, lapsed, "IN_PROGRESS");
        TOSS.removeStub(outage);
        // 장애를 지우기 전에 HALF_OPEN이 끼었다면(토스가 아직 503) 여기서 드러난다
        assertThat(pgToss().getState()).as("장애 제거 시점까지 OPEN").isEqualTo(State.OPEN);
        assertThat(TRANSITIONS).extracting(Enum::name).containsExactly("CLOSED_TO_OPEN");
        await().atMost(Duration.ofSeconds(20)).until(() -> pgToss().getState() == State.CLOSED);
        assertThat(TRANSITIONS)
                .extracting(Enum::name)
                .containsExactly("CLOSED_TO_OPEN", "OPEN_TO_HALF_OPEN", "HALF_OPEN_TO_CLOSED");
        assertThat(count(TOSS, "/v1/payments/pg-health-probe", false)).isPositive();
        await().atMost(Duration.ofSeconds(10))
                .until(() -> "SUCCEEDED".equals(refundRow(refund).get("status")));
        assertThat(count(TOSS, "/v1/payments/" + p1.paymentKey() + "/cancel")).isEqualTo(1);
        assertThat(count(MOCK2, CANCEL)).isZero();
        assertThat(paymentRow(p1)).containsEntry("status", "PARTIALLY_REFUNDED");

        // 마감이 장애 중에 지난 결과 불명 결제는 회복 뒤 마지막 조회를 1번만 받고 멈춘다
        await().atMost(Duration.ofSeconds(10))
                .until(() -> paymentRow(lapsed).get("next_check_at") == null);
        assertThat(count(TOSS, "/v1/payments/" + lapsed.paymentKey(), false)).isEqualTo(1);
        assertThat(paymentRow(lapsed))
                .containsEntry("status", "UNKNOWN")
                .containsEntry("pg_status", "IN_PROGRESS");

        // 새 결제 P3는 다시 토스로 간다
        Order p3 = create("TOSS");
        stubConfirm(TOSS, p3);
        approve(p3)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));
        assertThat(count(TOSS, CONFIRM)).isEqualTo(tossConfirms + 1);
        assertThat(custodyPgs(p3)).containsExactly("TOSS");
    }

    @Test
    @DisplayName(
            "[PAY-ROUTE-02][PAY-CB-02] 토스는 서킷이 열렸고 MOCK_2는 차단 플래그가 켜져 고를 PG가 없으면 결제 생성과 다시 고를 결제창이 503 PG_UNAVAILABLE이고 행을 만들거나 바꾸지 않는다")
    void noPgAvailableAnswers503WithoutTouchingRows() throws Exception {
        Order reselectable = create("TOSS");
        pgToss().transitionToOpenState();
        approve(reselectable).andExpect(status().isServiceUnavailable());
        mvc.perform(
                        MockMvcRequestBuilders.put("/v1/internal/pg-routing-blocks/MOCK_2")
                                .header("X-Service-Token", TOKEN))
                .andExpect(status().isOk());
        long payments = rows("payment");
        long sellerAmounts = rows("payment_seller_amount");
        Map<String, Object> before = checkoutColumns(reselectable);
        String orderRef = newOrderRef();

        createJson(orderRef)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("PG_UNAVAILABLE"));
        checkout(reselectable)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("PG_UNAVAILABLE"));

        assertThat(rows("payment")).isEqualTo(payments);
        assertThat(rows("payment_seller_amount")).isEqualTo(sellerAmounts);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM payment WHERE order_ref = ?",
                                Long.class,
                                orderRef))
                .isZero();
        assertThat(checkoutColumns(reselectable)).isEqualTo(before);
        assertThat(count(TOSS, CONFIRM)).isZero();
        assertThat(count(MOCK2, CONFIRM)).isZero();
    }

    @Test
    @DisplayName(
            "[PAY-ROUTE-05][PAY-ROUTE-03] 토스 차단 플래그를 켜면 서킷이 CLOSED여도 새 결제는 MOCK_2이고, 이미 토스로 승인한 결제의 환불은 토스로만 나간다")
    void manualBlockRoutesNewPaymentsOnly() throws Exception {
        Order onToss = create("TOSS");
        stubConfirm(TOSS, onToss);
        approve(onToss).andExpect(status().isOk());

        mvc.perform(
                        MockMvcRequestBuilders.put("/v1/internal/pg-routing-blocks/TOSS")
                                .header("X-Service-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.blocked").value(true));
        Order onMock2 = create("MOCK_2");
        stubConfirm(MOCK2, onMock2);
        approve(onMock2).andExpect(status().isOk());
        assertThat(custodyPgs(onMock2)).containsExactly("MOCK_2");

        // 100ms 재처리 스케줄러가 접수 직후 먼저 집을 수 있어 취소 응답을 접수 전에 건다
        String refundRequestId = UUID.randomUUID().toString();
        stubCancel(TOSS, onToss, refundRequestId);
        Refund refund = receive(onToss, refundRequestId);
        intake.execute(refund);

        await().atMost(Duration.ofSeconds(10))
                .until(() -> "SUCCEEDED".equals(refundRow(refund).get("status")));
        assertThat(count(TOSS, "/v1/payments/" + onToss.paymentKey() + "/cancel")).isEqualTo(1);
        assertThat(count(MOCK2, CANCEL)).isZero();
        assertThat(pgToss().getState()).isEqualTo(State.CLOSED);
    }

    // --- 도우미 ---

    CircuitBreaker pgToss() {
        return registry.circuitBreaker("pgToss");
    }

    static String newOrderRef() {
        return "FO-" + UUID.randomUUID().toString().substring(0, 13);
    }

    ResultActions createJson(String orderRef) throws Exception {
        return mvc.perform(
                MockMvcRequestBuilders.post("/v1/internal/payments")
                        .header("X-Service-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                PaymentApiTestSupport.body(
                                        orderRef,
                                        BUYER,
                                        AMOUNT,
                                        Instant.now().plusSeconds(600).toString())));
    }

    /** 결제를 만들고 응답·DB의 PG가 기대와 같은지 본다(PAY-ROUTE-01·04). */
    Order create(String expectedPg) throws Exception {
        String orderRef = newOrderRef();
        String body =
                createJson(orderRef)
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.data.pgProvider").value(expectedPg))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(paymentRow(orderRef)).containsEntry("pg_provider", expectedPg);
        return new Order(orderRef, "tgen_" + orderRef, JsonPath.read(body, "$.data.pgOrderId"));
    }

    ResultActions approve(Order o) throws Exception {
        return mvc.perform(
                MockMvcRequestBuilders.post(
                                "/v1/internal/payments/{orderRef}/approval", o.orderRef())
                        .header("X-Service-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
                                {"buyerId":"%s","paymentKey":"%s","pgOrderId":"%s","amount":%d}
                                """
                                        .formatted(BUYER, o.paymentKey(), o.pgOrderId(), AMOUNT)));
    }

    ResultActions checkout(Order o) throws Exception {
        return mvc.perform(
                MockMvcRequestBuilders.post(
                                "/v1/internal/payments/{orderRef}/checkouts", o.orderRef())
                        .header("X-Service-Token", TOKEN));
    }

    ResultActions query(Order o) throws Exception {
        return mvc.perform(
                MockMvcRequestBuilders.get("/v1/internal/payments/{orderRef}", o.orderRef())
                        .header("X-Service-Token", TOKEN));
    }

    /** 이 결제창의 승인에만 DONE으로 답한다. */
    static void stubConfirm(WireMockServer pg, Order o) {
        pg.stubFor(
                post(urlEqualTo(CONFIRM))
                        .withRequestBody(matchingJsonPath("$.orderId", equalTo(o.pgOrderId())))
                        .withRequestBody(matchingJsonPath("$.paymentKey", equalTo(o.paymentKey())))
                        .willReturn(
                                okJson(
                                        """
                                        {"paymentKey":"%s","orderId":"%s","status":"DONE","totalAmount":%d,
                                         "approvedAt":"2026-11-10T14:02:11+09:00","isPartialCancelable":true}
                                        """
                                                .formatted(
                                                        o.paymentKey(), o.pgOrderId(), AMOUNT))));
    }

    /** 이 환불의 부분 취소에 취소 내역(사유·금액·DONE)을 담아 답한다. */
    static void stubCancel(WireMockServer pg, Order o, String refundRequestId) {
        pg.stubFor(
                post(urlEqualTo("/v1/payments/" + o.paymentKey() + "/cancel"))
                        .willReturn(
                                okJson(
                                        """
                                        {"paymentKey":"%s","orderId":"%s","status":"PARTIAL_CANCELED","totalAmount":%d,
                                         "isPartialCancelable":true,
                                         "cancels":[{"transactionKey":"tx-%s","cancelReason":"고객 환불 %s",
                                                     "cancelAmount":%d,"cancelStatus":"DONE"}]}
                                        """
                                                .formatted(
                                                        o.paymentKey(),
                                                        o.pgOrderId(),
                                                        AMOUNT,
                                                        refundRequestId,
                                                        refundRequestId,
                                                        REFUND))));
    }

    static void stubQuery(WireMockServer pg, Order o, String pgStatus) {
        pg.stubFor(
                get(urlEqualTo("/v1/payments/" + o.paymentKey()))
                        .atPriority(5)
                        .willReturn(
                                okJson(
                                        """
                                        {"paymentKey":"%s","orderId":"%s","status":"%s","totalAmount":%d,
                                         "isPartialCancelable":true}
                                        """
                                                .formatted(
                                                        o.paymentKey(),
                                                        o.pgOrderId(),
                                                        pgStatus,
                                                        AMOUNT))));
    }

    /** POST 요청 수. 경로는 정규식이다. */
    static int count(WireMockServer pg, String path) {
        return count(pg, path, true);
    }

    static int count(WireMockServer pg, String path, boolean post) {
        return post
                ? pg.countRequestsMatching(postRequestedFor(urlMatching(path)).build()).getCount()
                : pg.countRequestsMatching(getRequestedFor(urlMatching(path)).build()).getCount();
    }

    /** Core가 보낸 것처럼 고객 환불(4000원) 요청을 접수한다. 실행은 테스트가 부른다. */
    Refund receive(Order o, String refundRequestId) {
        long paymentId =
                jdbc.queryForObject(
                        "SELECT id FROM payment WHERE order_ref = ?", Long.class, o.orderRef());
        ObjectNode request =
                RefundPostgresTestSupport.request(o.orderRef(), paymentId, "USER_REFUND");
        request.put("refundRequestId", refundRequestId);
        try {
            return intake.receive(RefundPostgresTestSupport.copy(request)).orElseThrow();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    long retryDueCalls() {
        return mockingDetails(userRefunds).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("retryDue"))
                .count();
    }

    Map<String, Object> paymentRow(Order o) {
        return paymentRow(o.orderRef());
    }

    Map<String, Object> paymentRow(String orderRef) {
        return jdbc.queryForMap(
                "SELECT status, pg_provider, pg_order_id, pg_status, next_check_at FROM payment"
                        + " WHERE order_ref = ?",
                orderRef);
    }

    Map<String, Object> checkoutColumns(Order o) {
        return jdbc.queryForMap(
                "SELECT checkout_seq, pg_order_id, pg_provider, updated_at FROM payment"
                        + " WHERE order_ref = ?",
                o.orderRef());
    }

    Map<String, Object> refundRow(Refund refund) {
        return jdbc.queryForMap(
                "SELECT status, attempt_count, next_attempt_at, check_deadline_at FROM refund"
                        + " WHERE id = ?",
                refund.getId());
    }

    /** 승인 분개의 PG 보관금 줄이 가리키는 PG(LED-06). */
    List<String> custodyPgs(Order o) {
        return jdbc.queryForList(
                "SELECT e.pg_provider FROM ledger_entry e"
                        + " JOIN ledger_journal j ON j.id = e.journal_id"
                        + " JOIN payment p ON j.ref_id = CAST(p.id AS VARCHAR)"
                        + " WHERE j.ref_type = 'PAYMENT_APPROVED' AND e.account = 'PG_CUSTODY'"
                        + " AND p.order_ref = ?",
                String.class,
                o.orderRef());
    }

    long rows(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }
}
