package com.shoppinglive.commercecore.order.client.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.shoppinglive.commercecore.order.client.payment.ApprovalResult.Outcome;
import com.shoppinglive.commercecore.order.dto.OrderPayment;
import com.shoppinglive.commercecore.order.dto.PaymentWindow;
import com.shoppinglive.commercecore.order.dto.SellerAmount;
import com.shoppinglive.commercecore.order.entity.Order;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

class PaymentClientTest {
    private static final UUID MEMBER_ID = UUID.fromString("5c2e8f1a-0000-4000-8000-6d4c0b9e7a13");
    private static final UUID SELLER_ID = UUID.fromString("3f2a1c00-0000-4000-8000-000000000001");

    private final ObjectMapper objectMapper =
            Jackson2ObjectMapperBuilder.json()
                    .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                    .build();
    private final Queue<Reply> replies = new LinkedList<>();
    private final List<Request> requests = new ArrayList<>();
    private HttpServer payment;
    private PaymentClient client;

    private record Reply(int status, String body) {}

    private record Request(String method, String path, String token, String body) {}

    @BeforeEach
    void startPayment() throws IOException {
        payment = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        payment.createContext(
                "/",
                exchange -> {
                    requests.add(
                            new Request(
                                    exchange.getRequestMethod(),
                                    exchange.getRequestURI().getPath(),
                                    exchange.getRequestHeaders().getFirst("X-Service-Token"),
                                    new String(
                                            exchange.getRequestBody().readAllBytes(),
                                            StandardCharsets.UTF_8)));
                    Reply reply = replies.remove();
                    byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(reply.status(), body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
        payment.start();
        RestClient.Builder builder =
                RestClient.builder()
                        .messageConverters(
                                converters ->
                                        converters.add(
                                                0,
                                                new MappingJackson2HttpMessageConverter(
                                                        objectMapper)));
        client =
                new PaymentClient(
                        builder,
                        objectMapper,
                        "http://localhost:" + payment.getAddress().getPort(),
                        "token");
    }

    @AfterEach
    void stopPayment() {
        payment.stop(0);
    }

    @Test
    @DisplayName("새 결제는 주문번호와 판매자별 금액만 보내고 받은 결제창을 사용한다")
    void createsPayment() throws Exception {
        reply(201, "{\"pgOrderId\":\"PG-1-1\",\"pgProvider\":\"TOSS\",\"amount\":1900}");
        assertThat(client.openPaymentWindow(orderPayment()))
                .isEqualTo(new PaymentWindow("PG-1-1", "TOSS", 1900));
        assertThat(requests).hasSize(1);
        assertThat(requests.getFirst().path()).isEqualTo("/v1/internal/payments");
        assertThat(requests.getFirst().token()).isEqualTo("token");
        JsonNode body = objectMapper.readTree(requests.getFirst().body());
        assertThat(body.path("orderRef").asText()).isEqualTo("PG-1");
        assertThat(body.path("buyerId").asText()).isEqualTo(MEMBER_ID.toString());
        assertThat(body.path("expiresAt").asText()).isEqualTo("2026-12-16T03:10:00Z");
        assertThat(body.path("sellerAmounts").toString())
                .isEqualTo("[{\"sellerId\":\"" + SELLER_ID + "\",\"amount\":1900}]");
    }

    @Test
    @DisplayName("이미 만든 결제는 결제창을 새로 연다")
    void reopensPaymentWindow() {
        reply(200, "{\"pgOrderId\":null,\"pgProvider\":\"TOSS\",\"amount\":1900}");
        reply(201, "{\"pgOrderId\":\"PG-1-2\",\"pgProvider\":\"MOCK_2\",\"amount\":1900}");
        assertThat(client.openPaymentWindow(orderPayment()).pgOrderId()).isEqualTo("PG-1-2");
        assertThat(requests.getLast().path()).isEqualTo("/v1/internal/payments/PG-1/checkouts");
    }

    @Test
    @DisplayName("결제를 만들지 못하거나 응답이 없으면 결제창을 열지 못했다고 알린다")
    void failsToOpenPaymentWindow() {
        error(409, "AMOUNT_CONFLICT");
        assertThatThrownBy(() -> client.openPaymentWindow(orderPayment()))
                .isInstanceOf(PaymentRequestFailedException.class)
                .hasMessageContaining("AMOUNT_CONFLICT");
        payment.stop(0);
        assertThatThrownBy(() -> client.openPaymentWindow(orderPayment()))
                .isInstanceOf(PaymentRequestFailedException.class);
    }

    @ParameterizedTest
    @DisplayName("승인 응답을 성공·확실한 거절·모름으로 나눈다")
    @CsvSource({
        "200, APPROVED, '', APPROVED",
        "202, PENDING, '', UNKNOWN",
        "422, DECLINED, DECLINED, DECLINED",
        "503, '', PG_UNAVAILABLE, DECLINED",
        "409, '', STALE_CHECKOUT, DECLINED",
        "400, '', ORDER_ID_MISMATCH, DECLINED",
        "400, '', AMOUNT_MISMATCH, DECLINED",
        "400, '', INVALID_REQUEST, DECLINED",
        "403, '', BUYER_MISMATCH, DECLINED",
        "404, '', PAYMENT_NOT_FOUND, DECLINED",
        "409, '', PAYMENT_CLOSED, UNKNOWN",
        "401, '', UNAUTHORIZED, UNKNOWN",
        "500, '', INTERNAL_ERROR, UNKNOWN",
        "200, SOMETHING_NEW, '', UNKNOWN"
    })
    void classifiesApprovalResponse(
            int status, String paymentStatus, String code, Outcome expected) {
        replies.add(
                new Reply(
                        status,
                        "{\"data\":{\"status\":\"%s\",\"message\":\"한도 초과\"},\"error\":{\"code\":\"%s\"}}"
                                .formatted(paymentStatus, code)));
        ApprovalResult result = approve();
        assertThat(result.outcome()).isEqualTo(expected);
        assertThat(result.message()).isEqualTo("DECLINED".equals(paymentStatus) ? "한도 초과" : null);
        assertThat(requests).hasSize(1);
    }

    @Test
    @DisplayName("승인 응답을 해석할 수 없거나 연결이 끊기면 실패로 단정하지 않는다")
    void treatsUnreadableApprovalAsUnknown() {
        replies.add(new Reply(503, "<html>gateway</html>"));
        assertThat(approve().outcome()).isEqualTo(Outcome.UNKNOWN);
        replies.add(new Reply(200, ""));
        assertThat(approve().outcome()).isEqualTo(Outcome.UNKNOWN);
        payment.stop(0);
        assertThat(approve().outcome()).isEqualTo(Outcome.UNKNOWN);
    }

    @ParameterizedTest
    @DisplayName("조회에서는 승인됐거나 결제창이 비워진 경우만 결과로 확정한다")
    @CsvSource({
        "APPROVED, '\"PG-1-1\"', APPROVED",
        "CREATED, 'null', DECLINED",
        "CREATED, '\"PG-1-1\"', UNKNOWN",
        "APPROVING, '\"PG-1-1\"', UNKNOWN",
        "UNKNOWN, '\"PG-1-1\"', UNKNOWN",
        "CANCELED, '\"PG-1-1\"', UNKNOWN"
    })
    void classifiesPaymentStatus(String status, String pgOrderId, Outcome expected) {
        reply(200, "{\"status\":\"" + status + "\",\"pgOrderId\":" + pgOrderId + "}");
        assertThat(client.findApprovalResult("PG-1").outcome()).isEqualTo(expected);
    }

    @Test
    @DisplayName("조회 오류는 결과로 확정하지 않고 응답이 없으면 호출자에게 알린다")
    void doesNotDecideWhenQueryFails() {
        error(404, "PAYMENT_NOT_FOUND");
        assertThat(client.findApprovalResult("PG-1").outcome()).isEqualTo(Outcome.UNKNOWN);
        payment.stop(0);
        assertThatThrownBy(() -> client.findApprovalResult("PG-1"))
                .isInstanceOf(RestClientException.class);
    }

    private ApprovalResult approve() {
        return client.approve(MEMBER_ID, "PG-1", "key", "PG-1-1", 1900);
    }

    private OrderPayment orderPayment() {
        return new OrderPayment(
                MEMBER_ID,
                "PG-1",
                Order.Status.PENDING,
                1900,
                Instant.parse("2026-12-16T03:10:00Z"),
                List.of(new SellerAmount(SELLER_ID, 1900)));
    }

    private void reply(int status, String data) {
        replies.add(new Reply(status, "{\"success\":true,\"data\":" + data + ",\"error\":null}"));
    }

    private void error(int status, String code) {
        replies.add(
                new Reply(
                        status,
                        "{\"success\":false,\"data\":null,\"error\":{\"code\":\"" + code + "\"}}"));
    }
}
