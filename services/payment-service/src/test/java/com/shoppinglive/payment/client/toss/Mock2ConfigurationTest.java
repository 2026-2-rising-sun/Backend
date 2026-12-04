package com.shoppinglive.payment.client.toss;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shoppinglive.payment.client.PgClients;
import com.shoppinglive.payment.client.PgProvider;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class Mock2ConfigurationTest {
    @Test
    @DisplayName("[PAY-ROUTE-03] MOCK_2 주소와 키가 빈 문자열이면 비활성으로 기동한다")
    void blankConfigurationIsDisabled() {
        context.withPropertyValues("payment.pg.mock2.base-url=", "payment.pg.mock2.secret-key=")
                .run(
                        c -> {
                            assertThat(c).hasNotFailed();
                            assertThatThrownBy(
                                            () ->
                                                    c.getBean(PgClients.class)
                                                            .forProvider(PgProvider.MOCK_2))
                                    .isInstanceOf(IllegalStateException.class);
                        });
    }

    @Test
    @DisplayName("[PAY-ROUTE-03] MOCK_2를 설정해도 토스 클라이언트 타입 주입은 토스 빈 하나로 정해진다")
    void configuredMock2DoesNotShadowToss() {
        context.withPropertyValues(
                        "payment.pg.mock2.base-url=http://localhost:2",
                        "payment.pg.mock2.secret-key=mock-test")
                .run(
                        c -> {
                            assertThat(c).hasNotFailed();
                            Object toss = c.getBean("tossPaymentsClient");
                            Object mock2 = c.getBean("mock2PaymentsClient");
                            assertThat(c.getBean(TossPaymentsClient.class)).isSameAs(toss);
                            PgClients clients = c.getBean(PgClients.class);
                            assertThat(clients.forProvider(PgProvider.TOSS)).isSameAs(toss);
                            assertThat(clients.forProvider(PgProvider.MOCK_2))
                                    .isSameAs(mock2)
                                    .isNotSameAs(toss);
                        });
    }

    @ParameterizedTest
    @CsvSource({"payment.pg.mock2.base-url=http://localhost:2", "payment.pg.mock2.secret-key=key"})
    @DisplayName("[PAY-ROUTE-03] MOCK_2 주소와 키 중 하나만 지정하면 기동하지 않는다")
    void incompleteConfigurationFails(String property) {
        context.withPropertyValues(property).run(c -> assertThat(c).hasFailed());
    }

    private final ApplicationContextRunner context =
            new ApplicationContextRunner()
                    .withUserConfiguration(TossClientConfiguration.class)
                    // 운영에서는 resilience4j 자동 설정이 만든다
                    .withBean(CircuitBreakerRegistry.class, CircuitBreakerRegistry::ofDefaults)
                    .withPropertyValues(
                            "payment.toss.base-url=http://localhost:1",
                            "payment.toss.secret-key=toss-test");

    @Test
    @DisplayName("[PAY-ROUTE-03] MOCK_2 설정이 없으면 요청 전에 명확히 실패한다")
    void missingConfiguration() {
        context.run(
                c ->
                        assertThatThrownBy(
                                        () ->
                                                c.getBean(PgClients.class)
                                                        .forProvider(PgProvider.MOCK_2))
                                .isInstanceOf(IllegalStateException.class)
                                .hasMessageContaining("MOCK_2"));
    }

    @ParameterizedTest
    @CsvSource({"200, Success", "401, NotSent", "403, Declined", "500, Unknown"})
    @DisplayName("[PAY-PG-01][PAY-PG-02][PAY-PG-03][PAY-PG-04] 설정한 MOCK_2 빈도 HTTP 응답을 같은 규칙으로 분류한다")
    void configuredBeanClassifies(int status, String expected) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/v1/payments/confirm",
                exchange -> {
                    String body =
                            status == 200
                                    ? "{\"paymentKey\":\"pk\",\"orderId\":\"order\",\"status\":\"DONE\",\"totalAmount\":100}"
                                    : "{\"code\":\"REJECT_CARD_PAYMENT\",\"message\":\"test\"}";
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status, bytes.length);
                    try (var output = exchange.getResponseBody()) {
                        output.write(bytes);
                    }
                });
        server.start();
        try {
            context.withPropertyValues(
                            "payment.pg.mock2.base-url=http://127.0.0.1:"
                                    + server.getAddress().getPort(),
                            "payment.pg.mock2.secret-key=mock-test",
                            "payment.pg.mock2.connect-timeout=1s",
                            "payment.pg.mock2.read-timeout=2s")
                    .run(
                            c -> {
                                TossResult result =
                                        c.getBean(PgClients.class)
                                                .forProvider(PgProvider.MOCK_2)
                                                .confirm("pk", "order", 100, "key");
                                assertThat(result.getClass().getSimpleName()).isEqualTo(expected);
                            });
        } finally {
            server.stop(0);
        }
    }
}
