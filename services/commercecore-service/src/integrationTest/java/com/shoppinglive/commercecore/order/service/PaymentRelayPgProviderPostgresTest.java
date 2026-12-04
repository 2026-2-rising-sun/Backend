package com.shoppinglive.commercecore.order.service;

import static com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.*;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.order.dto.CreateOrderSheetRequest;
import com.shoppinglive.commercecore.payment.relay.*;
import com.shoppinglive.common.core.BusinessException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

@SpringBootTest(
        properties = {
            "commerce.commission-rate=0.1250",
            "commercecore.product.lookup.mode=local",
            "commercecore.payment-relay.recovery-enabled=false"
        })
@AutoConfigureMockMvc
class PaymentRelayPgProviderPostgresTest extends OrderSheetPostgresSupport {
    private static final String SELLER_B = "44444444-4444-4444-8444-444444444444";
    private static final long PAYMENT_ID = 1001L;

    @Autowired PaymentRelayService relay;
    @Autowired PaymentRelayDispatcher relayDispatcher;
    @Autowired PaymentRelayStore relayStore;
    @Autowired ObjectMapper mapper;
    @MockitoBean PaymentRelayClient remote;

    @BeforeEach
    void setUpSeller() {
        jdbc.update("UPDATE product SET seller_id=? WHERE id=102", SELLER_B);
    }

    private MockRestServiceServer wireRealHttpClient() {
        var builder =
                RestClient.builder()
                        .baseUrl("http://payment-contract")
                        .defaultHeader("X-Service-Token", "relay-test");
        var server = MockRestServiceServer.bindTo(builder).build();
        var restClient = builder.build();
        var httpClient = new HttpPaymentRelayClient(restClient, restClient, mapper);
        when(remote.create(any())).thenAnswer(i -> httpClient.create(i.getArgument(0)));
        when(remote.checkout(anyString())).thenAnswer(i -> httpClient.checkout(i.getArgument(0)));
        when(remote.get(anyString())).thenAnswer(i -> httpClient.get(i.getArgument(0)));
        when(remote.approve(anyString(), any()))
                .thenAnswer(i -> httpClient.approve(i.getArgument(0), i.getArgument(1)));
        return server;
    }

    private String createRelayOrder(String key) {
        return relay.create(
                        MEMBER_A,
                        key,
                        new RelayOrderRequest(
                                List.of(
                                        new CreateOrderSheetRequest.Item(501L, 2),
                                        new CreateOrderSheetRequest.Item(502L, 1)),
                                null,
                                "구매자",
                                "01012345678",
                                9000L,
                                COUPON,
                                501L))
                .number();
    }

    private void prepareOrderWithProvider(String number, String pgProvider) {
        var state = relay.state(MEMBER_A, number);
        when(remote.create(any()))
                .thenReturn(
                        new Reply<>(
                                201,
                                true,
                                new Created(
                                        PAYMENT_ID,
                                        "CREATED",
                                        number + "-1",
                                        pgProvider,
                                        state.amount(),
                                        state.expiresAt()),
                                null,
                                null));
        relayDispatcher.dispatch(relay.prepare(MEMBER_A, number));
    }

    @Test
    @DisplayName("[#455] Payment 실제 응답 JSON(생성·결제창)의 pgProvider가 저장되고 주문 결제 상태 응답에 전달된다")
    void relaysPgProviderFromRealPaymentJsonToOrderResponses() throws Exception {
        var server = wireRealHttpClient();
        String number = createRelayOrder("consumer-json");
        var beforePrepare = relay.state(MEMBER_A, number);
        assertThat(beforePrepare.pgOrderId()).isNull();
        assertThat(beforePrepare.pgProvider()).isNull();

        server.expect(requestTo("http://payment-contract/v1/internal/payments"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(
                        withStatus(HttpStatus.CREATED)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(
                                        """
                                        {
                                          "success": true,
                                          "data": {
                                            "paymentId": 1001,
                                            "status": "CREATED",
                                            "pgOrderId": "%s-1",
                                            "pgProvider": "TOSS",
                                            "amount": 9000,
                                            "expiresAt": "%s"
                                          },
                                          "error": null
                                        }
                                        """
                                                .formatted(number, beforePrepare.expiresAt())));

        mvc.perform(
                        post("/v1/order-sheets/{number}/payment", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pgOrderId").value(number + "-1"))
                .andExpect(jsonPath("$.pgProvider").value("TOSS"));

        mvc.perform(
                        get("/v1/order-sheets/{number}", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.pgOrderId").value(number + "-1"))
                .andExpect(jsonPath("$.payment.pgProvider").value("TOSS"));

        mvc.perform(get("/v1/order-sheets/active").header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.pgOrderId").value(number + "-1"))
                .andExpect(jsonPath("$.payment.pgProvider").value("TOSS"));

        server.verify();
        server.reset();

        server.expect(
                        requestTo(
                                "http://payment-contract/v1/internal/payments/"
                                        + number
                                        + "/checkouts"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(
                        withStatus(HttpStatus.CREATED)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(
                                        """
                                        {
                                          "success": true,
                                          "data": {
                                            "pgOrderId": "%s-2",
                                            "pgProvider": "MOCK_2",
                                            "amount": 9000,
                                            "expiresAt": "%s"
                                          },
                                          "error": null
                                        }
                                        """
                                                .formatted(number, beforePrepare.expiresAt())));

        mvc.perform(
                        post("/v1/order-sheets/{number}/payment/checkouts", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pgOrderId").value(number + "-2"))
                .andExpect(jsonPath("$.pgProvider").value("MOCK_2"));

        server.verify();
    }

    @Test
    @DisplayName(
            "[#455] bindPreparedPayment·updatePgOrderId·closeDeclinedCheckout는 각각 단일 SQL UPDATE로 pg_order_id와 pg_provider를 함께 바꾼다")
    void updatesPgOrderIdAndPgProviderAtomicallyInSingleSqlStatement() throws Exception {
        assertThat(
                        jdbc.queryForList(
                                """
                                SELECT column_name
                                FROM information_schema.columns
                                WHERE table_schema = current_schema()
                                  AND table_name = 'order_payment_relay'
                                  AND column_name = 'pg_provider'
                                """,
                                String.class))
                .containsExactly("pg_provider");

        jdbc.execute(
                """
                CREATE TABLE test_relay_update_audit (
                    seq BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                    old_pg_order_id VARCHAR(64),
                    new_pg_order_id VARCHAR(64),
                    old_pg_provider VARCHAR(32),
                    new_pg_provider VARCHAR(32),
                    new_status VARCHAR(32)
                )
                """);
        jdbc.execute(
                """
                CREATE OR REPLACE FUNCTION fn_test_relay_update_audit() RETURNS trigger AS $$
                BEGIN
                    INSERT INTO test_relay_update_audit(
                        old_pg_order_id, new_pg_order_id, old_pg_provider, new_pg_provider, new_status)
                    VALUES (
                        OLD.pg_order_id, NEW.pg_order_id, OLD.pg_provider, NEW.pg_provider, NEW.payment_status);
                    RETURN NEW;
                END;
                $$ LANGUAGE plpgsql
                """);
        jdbc.execute(
                """
                CREATE TRIGGER trg_test_relay_update_audit
                AFTER UPDATE ON order_payment_relay
                FOR EACH ROW EXECUTE FUNCTION fn_test_relay_update_audit()
                """);
        try {
            String number = createRelayOrder("atomic-updates");
            var initial = relay.state(MEMBER_A, number);

            // 1. bindPreparedPayment: (null, null) -> (number-1, TOSS) 단일 UPDATE
            jdbc.update("DELETE FROM test_relay_update_audit");
            prepareOrderWithProvider(number, "TOSS");
            var bindRows =
                    jdbc.queryForList("SELECT * FROM test_relay_update_audit ORDER BY seq ASC");
            assertThat(bindRows).hasSize(1);
            assertThat(bindRows.getFirst())
                    .containsEntry("old_pg_order_id", null)
                    .containsEntry("new_pg_order_id", number + "-1")
                    .containsEntry("old_pg_provider", null)
                    .containsEntry("new_pg_provider", "TOSS")
                    .containsEntry("new_status", "CREATED");

            // 2. updatePgOrderId: (number-1, TOSS) -> (number-2, MOCK_2) 단일 UPDATE
            jdbc.update("DELETE FROM test_relay_update_audit");
            when(remote.checkout(number))
                    .thenReturn(
                            new Reply<>(
                                    201,
                                    true,
                                    new Checkout(
                                            number + "-2",
                                            "MOCK_2",
                                            initial.amount(),
                                            initial.expiresAt()),
                                    null,
                                    null));
            relayDispatcher.checkout(MEMBER_A, number);
            var checkoutRows =
                    jdbc.queryForList("SELECT * FROM test_relay_update_audit ORDER BY seq ASC");
            assertThat(checkoutRows).hasSize(1);
            assertThat(checkoutRows.getFirst())
                    .containsEntry("old_pg_order_id", number + "-1")
                    .containsEntry("new_pg_order_id", number + "-2")
                    .containsEntry("old_pg_provider", "TOSS")
                    .containsEntry("new_pg_provider", "MOCK_2")
                    .containsEntry("new_status", "CREATED");

            // 3. closeDeclinedCheckout: (number-2, MOCK_2) -> (null, null) 단일 UPDATE
            var delivery =
                    relay.acceptApproval(
                            MEMBER_A,
                            number,
                            "decline-atomic",
                            new Approval(MEMBER_A, "pg-key", number + "-2", initial.amount()));
            jdbc.update("DELETE FROM test_relay_update_audit");
            relay.applyPaymentDecline(delivery, Map.of("status", "DECLINED"));
            var declineRows =
                    jdbc.queryForList("SELECT * FROM test_relay_update_audit ORDER BY seq ASC");
            assertThat(declineRows).hasSize(1);
            assertThat(declineRows.getFirst())
                    .containsEntry("old_pg_order_id", number + "-2")
                    .containsEntry("new_pg_order_id", null)
                    .containsEntry("old_pg_provider", "MOCK_2")
                    .containsEntry("new_pg_provider", null)
                    .containsEntry("new_status", "DECLINED");

            mvc.perform(
                            get("/v1/order-sheets/{number}", number)
                                    .header("Authorization", bearer(MEMBER_A)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.payment.orderStatus").value("PENDING"))
                    .andExpect(jsonPath("$.payment.paymentStatus").value("DECLINED"))
                    .andExpect(jsonPath("$.payment.pgOrderId").value(nullValue()))
                    .andExpect(jsonPath("$.payment.pgProvider").value(nullValue()));
        } finally {
            jdbc.execute(
                    "DROP TRIGGER IF EXISTS trg_test_relay_update_audit ON order_payment_relay");
            jdbc.execute("DROP FUNCTION IF EXISTS fn_test_relay_update_audit()");
            jdbc.execute("DROP TABLE IF EXISTS test_relay_update_audit");
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "KAKAO", "toss"})
    @DisplayName("[#455] 생성 응답에 pgProvider가 없거나 모르는 값이면 거부하고 기존 데이터를 유지한다")
    void rejectsMissingOrUnknownPgProviderOnCreateWithoutMutatingData(String invalidPgProvider) {
        String number = createRelayOrder("invalid-create-" + invalidPgProvider);
        var before = relay.state(MEMBER_A, number);
        when(remote.create(any()))
                .thenReturn(
                        new Reply<>(
                                201,
                                true,
                                new Created(
                                        PAYMENT_ID,
                                        "CREATED",
                                        number + "-1",
                                        invalidPgProvider,
                                        before.amount(),
                                        before.expiresAt()),
                                null,
                                null));

        assertThatThrownBy(() -> relayDispatcher.dispatch(relay.prepare(MEMBER_A, number)))
                .isInstanceOf(BusinessException.class);

        var after = relay.state(MEMBER_A, number);
        assertThat(after.paymentId()).isNull();
        assertThat(after.paymentStatus()).isEqualTo("PREPARING");
        assertThat(after.pgOrderId()).isNull();
        assertThat(after.pgProvider()).isNull();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "KAKAO", "toss"})
    @DisplayName("[#455] 결제창 재오픈 응답에 pgProvider가 없거나 모르는 값이면 거부하고 기존 결제창을 유지한다")
    void rejectsMissingOrUnknownPgProviderOnCheckoutWithoutMutatingData(String invalidPgProvider)
            throws Exception {
        String number = createRelayOrder("invalid-checkout-" + invalidPgProvider);
        prepareOrderWithProvider(number, "TOSS");
        var prepared = relay.state(MEMBER_A, number);
        when(remote.checkout(number))
                .thenReturn(
                        new Reply<>(
                                201,
                                true,
                                new Checkout(
                                        number + "-2",
                                        invalidPgProvider,
                                        prepared.amount(),
                                        prepared.expiresAt()),
                                null,
                                null));

        mvc.perform(
                        post("/v1/order-sheets/{number}/payment/checkouts", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isConflict());

        var after = relay.state(MEMBER_A, number);
        assertThat(after.pgOrderId()).isEqualTo(number + "-1");
        assertThat(after.pgProvider()).isEqualTo("TOSS");
        assertThat(after.paymentStatus()).isEqualTo("CREATED");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "KAKAO", "toss"})
    @DisplayName("[#455] 조회 응답에 pgProvider가 없거나 모르는 값이면 거부하고 승인·상태를 바꾸지 않는다")
    void rejectsMissingOrUnknownPgProviderOnLookupWithoutMutatingData(String invalidPgProvider) {
        String number = createRelayOrder("invalid-lookup-" + invalidPgProvider);
        prepareOrderWithProvider(number, "TOSS");
        var prepared = relay.state(MEMBER_A, number);
        var delivery =
                relay.acceptApproval(
                        MEMBER_A,
                        number,
                        "invalid-lookup-key",
                        new Approval(MEMBER_A, "pg-key", number + "-1", prepared.amount()));
        when(remote.get(number))
                .thenReturn(
                        new Reply<>(
                                200,
                                true,
                                new Lookup(
                                        PAYMENT_ID,
                                        "CREATED",
                                        prepared.amount(),
                                        0,
                                        number + "-1",
                                        invalidPgProvider,
                                        null),
                                null,
                                null));
        when(remote.approve(eq(number), any()))
                .thenReturn(
                        new Reply<>(
                                202,
                                true,
                                new ApprovalResult(PAYMENT_ID, "PENDING", null, null),
                                null,
                                null));

        assertThatThrownBy(() -> relayDispatcher.dispatch(delivery))
                .isInstanceOf(IllegalArgumentException.class);

        verify(remote, never()).approve(anyString(), any());
        var after = relay.state(MEMBER_A, number);
        assertThat(after.orderStatus()).isEqualTo("PROCESSING");
        assertThat(after.pgOrderId()).isEqualTo(number + "-1");
        assertThat(after.pgProvider()).isEqualTo("TOSS");
    }

    @Test
    @DisplayName("[#455] 승인 직후 조회 응답에 모르는 pgProvider가 오면 거부하고 주문을 PAID로 바꾸지 않는다")
    void rejectsUnknownPgProviderOnPostApprovalLookup() {
        String number = createRelayOrder("invalid-post-approve-lookup");
        prepareOrderWithProvider(number, "TOSS");
        var prepared = relay.state(MEMBER_A, number);
        var delivery =
                relay.acceptApproval(
                        MEMBER_A,
                        number,
                        "post-lookup-key",
                        new Approval(MEMBER_A, "pg-key", number + "-1", prepared.amount()));
        when(remote.get(number))
                .thenReturn(
                        new Reply<>(
                                200,
                                true,
                                new Lookup(
                                        PAYMENT_ID,
                                        "CREATED",
                                        prepared.amount(),
                                        0,
                                        number + "-1",
                                        "TOSS",
                                        null),
                                null,
                                null))
                .thenReturn(
                        new Reply<>(
                                200,
                                true,
                                new Lookup(
                                        PAYMENT_ID,
                                        "APPROVED",
                                        prepared.amount(),
                                        0,
                                        number + "-1",
                                        "UNKNOWN_PG",
                                        Instant.now()),
                                null,
                                null));
        when(remote.approve(eq(number), any()))
                .thenReturn(
                        new Reply<>(
                                200,
                                true,
                                new ApprovalResult(PAYMENT_ID, "APPROVED", null, null),
                                null,
                                null));

        assertThatThrownBy(() -> relayDispatcher.dispatch(delivery))
                .isInstanceOf(IllegalArgumentException.class);

        var after = relay.state(MEMBER_A, number);
        assertThat(after.orderStatus()).isEqualTo("PROCESSING");
        assertThat(after.pgOrderId()).isEqualTo(number + "-1");
        assertThat(after.pgProvider()).isEqualTo("TOSS");
    }

    @Test
    @DisplayName(
            "[#455] 결제창 재오픈 시 Payment 503 PG_UNAVAILABLE은 409로 바꾸지 않고 503 PG_UNAVAILABLE로 전달하며 기존 결제창을 유지한다")
    void passesThroughCheckout503PgUnavailableWithoutChangingStoredCheckout() throws Exception {
        var server = wireRealHttpClient();
        String number = createRelayOrder("checkout-503");
        var beforePrepare = relay.state(MEMBER_A, number);

        server.expect(requestTo("http://payment-contract/v1/internal/payments"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(
                        withStatus(HttpStatus.CREATED)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(
                                        """
                                        {
                                          "success": true,
                                          "data": {
                                            "paymentId": 1001,
                                            "status": "CREATED",
                                            "pgOrderId": "%s-1",
                                            "pgProvider": "TOSS",
                                            "amount": 9000,
                                            "expiresAt": "%s"
                                          },
                                          "error": null
                                        }
                                        """
                                                .formatted(number, beforePrepare.expiresAt())));
        relayDispatcher.dispatch(relay.prepare(MEMBER_A, number));
        server.verify();
        server.reset();

        server.expect(
                        requestTo(
                                "http://payment-contract/v1/internal/payments/"
                                        + number
                                        + "/checkouts"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(
                        withStatus(HttpStatus.SERVICE_UNAVAILABLE)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(
                                        """
                                        {
                                          "success": false,
                                          "data": null,
                                          "error": {
                                            "code": "PG_UNAVAILABLE",
                                            "message": "지금 결제를 받을 수 있는 PG가 없습니다.",
                                            "requestId": "7f1c2b3a-0000-4000-8000-000000000001"
                                          }
                                        }
                                        """));

        mvc.perform(
                        post("/v1/order-sheets/{number}/payment/checkouts", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").value(nullValue()))
                .andExpect(jsonPath("$.error.code").value("PG_UNAVAILABLE"))
                .andExpect(jsonPath("$.error.message").value("지금 결제를 받을 수 있는 PG가 없습니다."))
                .andExpect(jsonPath("$.error.requestId").isNotEmpty());

        var after = relay.state(MEMBER_A, number);
        assertThat(after.orderStatus()).isEqualTo("PENDING");
        assertThat(after.paymentStatus()).isEqualTo("CREATED");
        assertThat(after.pgOrderId()).isEqualTo(number + "-1");
        assertThat(after.pgProvider()).isEqualTo("TOSS");

        server.verify();
        server.reset();

        server.expect(
                        requestTo(
                                "http://payment-contract/v1/internal/payments/"
                                        + number
                                        + "/checkouts"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(
                        withStatus(HttpStatus.CONFLICT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(
                                        """
                                        {
                                          "success": false,
                                          "data": null,
                                          "error": {
                                            "code": "PAYMENT_CLOSED",
                                            "message": "이미 종료된 결제입니다.",
                                            "requestId": "7f1c2b3a-0000-4000-8000-000000000002"
                                          }
                                        }
                                        """));

        mvc.perform(
                        post("/v1/order-sheets/{number}/payment/checkouts", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));

        server.verify();
    }

    @Test
    @DisplayName("[#455] 첫 결제창 생성 시 Payment 503 PG_UNAVAILABLE은 기존처럼 재전달(UNKNOWN)로 기록하고 재시도로 준비한다")
    void recordsFirstPrepare503ForRetryAndPreparesLater() throws Exception {
        var server = wireRealHttpClient();
        String number = createRelayOrder("first-prepare-503");
        var initial = relay.state(MEMBER_A, number);

        server.expect(requestTo("http://payment-contract/v1/internal/payments"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(
                        withStatus(HttpStatus.SERVICE_UNAVAILABLE)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(
                                        """
                                        {
                                          "success": false,
                                          "data": null,
                                          "error": {
                                            "code": "PG_UNAVAILABLE",
                                            "message": "지금 결제를 받을 수 있는 PG가 없습니다.",
                                            "requestId": "7f1c2b3a-0000-4000-8000-000000000003"
                                          }
                                        }
                                        """));

        mvc.perform(
                        post("/v1/order-sheets/{number}/payment/checkouts", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderStatus").value("PENDING"))
                .andExpect(jsonPath("$.paymentStatus").value("PREPARING"))
                .andExpect(jsonPath("$.pgOrderId").value(nullValue()))
                .andExpect(jsonPath("$.pgProvider").value(nullValue()));

        assertThat(deliveries.findDelivery(paymentGroupId(number), "PREPARE").status())
                .isEqualTo("UNKNOWN");

        server.verify();
        server.reset();

        server.expect(requestTo("http://payment-contract/v1/internal/payments"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(
                        withStatus(HttpStatus.CREATED)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(
                                        """
                                        {
                                          "success": true,
                                          "data": {
                                            "paymentId": 1001,
                                            "status": "CREATED",
                                            "pgOrderId": "%s-1",
                                            "pgProvider": "MOCK_2",
                                            "amount": 9000,
                                            "expiresAt": "%s"
                                          },
                                          "error": null
                                        }
                                        """
                                                .formatted(number, initial.expiresAt())));

        mvc.perform(
                        post("/v1/order-sheets/{number}/payment", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentStatus").value("CREATED"))
                .andExpect(jsonPath("$.pgOrderId").value(number + "-1"))
                .andExpect(jsonPath("$.pgProvider").value("MOCK_2"));

        server.verify();
    }

    @Test
    @DisplayName(
            "[#455] 서킷에 막힌 승인(503) 뒤 조회가 CREATED·pgOrderId null이면 결제 대기로 복귀하고 재오픈 시 MOCK_2가 저장된다")
    void blockedApprovalReturnsToPendingAndReopenStoresMock2Provider() throws Exception {
        var server = wireRealHttpClient();
        String number = createRelayOrder("s1-failover");
        var initial = relay.state(MEMBER_A, number);

        // 1. 첫 결제창 생성: TOSS
        server.expect(requestTo("http://payment-contract/v1/internal/payments"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(
                        withStatus(HttpStatus.CREATED)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(
                                        """
                                        {
                                          "success": true,
                                          "data": {
                                            "paymentId": 1001,
                                            "status": "CREATED",
                                            "pgOrderId": "%s-1",
                                            "pgProvider": "TOSS",
                                            "amount": 9000,
                                            "expiresAt": "%s"
                                          },
                                          "error": null
                                        }
                                        """
                                                .formatted(number, initial.expiresAt())));
        relayDispatcher.dispatch(relay.prepare(MEMBER_A, number));
        assertThat(relay.state(MEMBER_A, number).pgProvider()).isEqualTo("TOSS");
        server.verify();
        server.reset();

        // 2. 승인 요청: 조회 CREATED(number-1, TOSS) -> 승인 503 PG_UNAVAILABLE -> 202 PROCESSING
        server.expect(requestTo("http://payment-contract/v1/internal/payments/" + number))
                .andExpect(method(HttpMethod.GET))
                .andRespond(
                        withSuccess(
                                """
                                {
                                  "success": true,
                                  "data": {
                                    "paymentId": 1001,
                                    "status": "CREATED",
                                    "amount": 9000,
                                    "refundedAmount": 0,
                                    "pgOrderId": "%s-1",
                                    "pgProvider": "TOSS",
                                    "approvedAt": null
                                  },
                                  "error": null
                                }
                                """
                                        .formatted(number),
                                MediaType.APPLICATION_JSON));
        server.expect(
                        requestTo(
                                "http://payment-contract/v1/internal/payments/"
                                        + number
                                        + "/approval"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(
                        withStatus(HttpStatus.SERVICE_UNAVAILABLE)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(
                                        """
                                        {
                                          "success": false,
                                          "data": null,
                                          "error": {
                                            "code": "PG_UNAVAILABLE",
                                            "message": "결제사에 연결하지 못했습니다. 잠시 후 다시 시도해 주세요.",
                                            "requestId": "7f1c2b3a-0000-4000-8000-000000000004"
                                          }
                                        }
                                        """));

        mvc.perform(
                        post("/v1/order-sheets/{number}/payment/approval", number)
                                .header("Authorization", bearer(MEMBER_A))
                                .header("X-Idempotency-Key", "s1-approve-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"paymentKey":"toss-auth-key","pgOrderId":"%s-1","amount":9000}
                                        """
                                                .formatted(number)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.orderStatus").value("PROCESSING"));
        server.verify();
        server.reset();

        // 3. 다음 전달 조회: CREATED + pgOrderId null -> Core 거절 경로로 PENDING_PAYMENT 복귀,
        // pgOrderId·pgProvider null
        server.expect(requestTo("http://payment-contract/v1/internal/payments/" + number))
                .andExpect(method(HttpMethod.GET))
                .andRespond(
                        withSuccess(
                                """
                                {
                                  "success": true,
                                  "data": {
                                    "paymentId": 1001,
                                    "status": "CREATED",
                                    "amount": 9000,
                                    "refundedAmount": 0,
                                    "pgOrderId": null,
                                    "pgProvider": "TOSS",
                                    "approvedAt": null
                                  },
                                  "error": null
                                }
                                """,
                                MediaType.APPLICATION_JSON));

        var approvalDelivery = deliveries.findDelivery(paymentGroupId(number), "APPROVAL");
        relayDispatcher.dispatch(approvalDelivery);

        mvc.perform(
                        get("/v1/order-sheets/{number}", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.orderStatus").value("PENDING"))
                .andExpect(jsonPath("$.payment.paymentStatus").value("DECLINED"))
                .andExpect(jsonPath("$.payment.pgOrderId").value(nullValue()))
                .andExpect(jsonPath("$.payment.pgProvider").value(nullValue()));
        assertThat(reserved(501)).isEqualTo(2);
        assertThat(couponStatus()).isEqualTo("RESERVED");
        server.verify();
        server.reset();

        // 4. 결제창 재오픈: Payment가 MOCK_2 선택 -> Core가 pgOrderId·pgProvider=MOCK_2 저장·전달
        server.expect(
                        requestTo(
                                "http://payment-contract/v1/internal/payments/"
                                        + number
                                        + "/checkouts"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(
                        withStatus(HttpStatus.CREATED)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(
                                        """
                                        {
                                          "success": true,
                                          "data": {
                                            "pgOrderId": "%s-2",
                                            "pgProvider": "MOCK_2",
                                            "amount": 9000,
                                            "expiresAt": "%s"
                                          },
                                          "error": null
                                        }
                                        """
                                                .formatted(number, initial.expiresAt())));

        mvc.perform(
                        post("/v1/order-sheets/{number}/payment/checkouts", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderStatus").value("PENDING"))
                .andExpect(jsonPath("$.paymentStatus").value("CREATED"))
                .andExpect(jsonPath("$.pgOrderId").value(number + "-2"))
                .andExpect(jsonPath("$.pgProvider").value("MOCK_2"));
        server.verify();
        server.reset();

        // 5. 새 결제창(MOCK_2)으로 승인 성공 -> PAID
        server.expect(requestTo("http://payment-contract/v1/internal/payments/" + number))
                .andExpect(method(HttpMethod.GET))
                .andRespond(
                        withSuccess(
                                """
                                {
                                  "success": true,
                                  "data": {
                                    "paymentId": 1001,
                                    "status": "CREATED",
                                    "amount": 9000,
                                    "refundedAmount": 0,
                                    "pgOrderId": "%s-2",
                                    "pgProvider": "MOCK_2",
                                    "approvedAt": null
                                  },
                                  "error": null
                                }
                                """
                                        .formatted(number),
                                MediaType.APPLICATION_JSON));
        server.expect(
                        requestTo(
                                "http://payment-contract/v1/internal/payments/"
                                        + number
                                        + "/approval"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(
                        withSuccess(
                                """
                                {"success":true,"data":{"paymentId":1001,"status":"APPROVED"},"error":null}
                                """,
                                MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://payment-contract/v1/internal/payments/" + number))
                .andExpect(method(HttpMethod.GET))
                .andRespond(
                        withSuccess(
                                """
                                {
                                  "success": true,
                                  "data": {
                                    "paymentId": 1001,
                                    "status": "APPROVED",
                                    "amount": 9000,
                                    "refundedAmount": 0,
                                    "pgOrderId": "%s-2",
                                    "pgProvider": "MOCK_2",
                                    "approvedAt": "2026-11-10T05:03:11Z"
                                  },
                                  "error": null
                                }
                                """
                                        .formatted(number),
                                MediaType.APPLICATION_JSON));

        mvc.perform(
                        post("/v1/order-sheets/{number}/payment/approval", number)
                                .header("Authorization", bearer(MEMBER_A))
                                .header("X-Idempotency-Key", "s1-approve-2")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"paymentKey":"mock2-auth-key","pgOrderId":"%s-2","amount":9000}
                                        """
                                                .formatted(number)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderStatus").value("PAID"))
                .andExpect(jsonPath("$.pgOrderId").value(number + "-2"))
                .andExpect(jsonPath("$.pgProvider").value("MOCK_2"));

        server.verify();
    }

    @Test
    @DisplayName("[#455] 동시 결제창 재오픈이 경합해도 pg_order_id와 pg_provider는 항상 같은 응답 짝으로 저장된다")
    void concurrentCheckoutsAlwaysStoreMatchingPgOrderIdAndPgProviderPair() throws Exception {
        String number = createRelayOrder("concurrent-reopen");
        prepareOrderWithProvider(number, "TOSS");
        var prepared = relay.state(MEMBER_A, number);

        try (var workers = Executors.newFixedThreadPool(2)) {
            for (int round = 1; round <= 5; round++) {
                String tossOrderId = number + "-" + (round * 2);
                String mockOrderId = number + "-" + (round * 2 + 1);
                var barrier = new CyclicBarrier(2);
                Future<?> first =
                        workers.submit(
                                () -> {
                                    await(barrier);
                                    relay.checkout(
                                            MEMBER_A,
                                            number,
                                            new Checkout(
                                                    tossOrderId,
                                                    "TOSS",
                                                    prepared.amount(),
                                                    prepared.expiresAt()));
                                });
                Future<?> second =
                        workers.submit(
                                () -> {
                                    await(barrier);
                                    relay.checkout(
                                            MEMBER_A,
                                            number,
                                            new Checkout(
                                                    mockOrderId,
                                                    "MOCK_2",
                                                    prepared.amount(),
                                                    prepared.expiresAt()));
                                });
                first.get(10, TimeUnit.SECONDS);
                second.get(10, TimeUnit.SECONDS);

                var state = relay.state(MEMBER_A, number);
                var binding = relayStore.binding(paymentGroupId(number));
                assertThat(java.util.Arrays.asList(state.pgOrderId(), state.pgProvider()))
                        .isIn(List.of(tossOrderId, "TOSS"), List.of(mockOrderId, "MOCK_2"));
                assertThat(binding.pgOrderId()).isEqualTo(state.pgOrderId());
                assertThat(binding.pgProvider()).isEqualTo(state.pgProvider());
            }
        }
    }

    @Test
    @DisplayName(
            "[#455] 구 Core가 pg_order_id만 비워 pg_provider가 남은 행을 읽어도 RelayPaymentState는 둘 다 null로 반환하고 재오픈으로 정상 갱신된다")
    void readsNullPgProviderWhenLegacyRowHasNullPgOrderIdAndDanglingPgProvider() throws Exception {
        String number = createRelayOrder("legacy-dangling-provider");
        prepareOrderWithProvider(number, "TOSS");
        var prepared = relay.state(MEMBER_A, number);

        // 롤링 배포 중 구 Core의 closeDeclinedCheckout이 pg_order_id만 비우고 pg_provider를 남긴 상태
        assertThatCode(
                        () ->
                                jdbc.update(
                                        "UPDATE order_payment_relay SET payment_status='DECLINED', pg_order_id=NULL WHERE payment_group_id=?",
                                        paymentGroupId(number)))
                .doesNotThrowAnyException();

        mvc.perform(
                        get("/v1/order-sheets/{number}", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.paymentStatus").value("DECLINED"))
                .andExpect(jsonPath("$.payment.pgOrderId").value(nullValue()))
                .andExpect(jsonPath("$.payment.pgProvider").value(nullValue()));

        when(remote.checkout(number))
                .thenReturn(
                        new Reply<>(
                                201,
                                true,
                                new Checkout(
                                        number + "-2",
                                        "MOCK_2",
                                        prepared.amount(),
                                        prepared.expiresAt()),
                                null,
                                null));

        mvc.perform(
                        post("/v1/order-sheets/{number}/payment/checkouts", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pgOrderId").value(number + "-2"))
                .andExpect(jsonPath("$.pgProvider").value("MOCK_2"));

        var binding = relayStore.binding(paymentGroupId(number));
        assertThat(binding.pgOrderId()).isEqualTo(number + "-2");
        assertThat(binding.pgProvider()).isEqualTo("MOCK_2");
    }

    @Test
    @DisplayName(
            "[#455] 구 Core가 pg_order_id만 쓰고 pg_provider를 비워 둔 행을 읽으면 TOSS로 보정해 계약 위반 없이 반환하고 재오픈으로 실제 PG가 채워진다")
    void readsTossFallbackWhenLegacyRowHasPgOrderIdWithoutPgProvider() throws Exception {
        String number = createRelayOrder("legacy-missing-provider");
        prepareOrderWithProvider(number, "TOSS");
        var prepared = relay.state(MEMBER_A, number);

        // 롤링 배포·롤백 중 구 Core의 bindPreparedPayment/updatePgOrderId가 pg_provider 없이 쓴 상태
        assertThatCode(
                        () ->
                                jdbc.update(
                                        "UPDATE order_payment_relay SET pg_provider=NULL WHERE payment_group_id=?",
                                        paymentGroupId(number)))
                .doesNotThrowAnyException();

        mvc.perform(
                        get("/v1/order-sheets/{number}", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.pgOrderId").value(number + "-1"))
                .andExpect(jsonPath("$.payment.pgProvider").value("TOSS"));

        when(remote.checkout(number))
                .thenReturn(
                        new Reply<>(
                                201,
                                true,
                                new Checkout(
                                        number + "-2",
                                        "MOCK_2",
                                        prepared.amount(),
                                        prepared.expiresAt()),
                                null,
                                null));

        mvc.perform(
                        post("/v1/order-sheets/{number}/payment/checkouts", number)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pgOrderId").value(number + "-2"))
                .andExpect(jsonPath("$.pgProvider").value("MOCK_2"));

        var binding = relayStore.binding(paymentGroupId(number));
        assertThat(binding.pgOrderId()).isEqualTo(number + "-2");
        assertThat(binding.pgProvider()).isEqualTo("MOCK_2");
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
