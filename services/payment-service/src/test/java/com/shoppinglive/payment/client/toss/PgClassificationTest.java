package com.shoppinglive.payment.client.toss;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.shoppinglive.payment.client.PgCircuit;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class PgClassificationTest {
    static Stream<Arguments> cases() {
        return Stream.of("https://toss.test", "https://mock2.test")
                .flatMap(
                        base ->
                                Stream.of(
                                        Arguments.of(
                                                base,
                                                HttpStatus.UNAUTHORIZED,
                                                "UNAUTHORIZED_KEY",
                                                TossResult.NotSent.class),
                                        Arguments.of(
                                                base,
                                                HttpStatus.FORBIDDEN,
                                                "REJECT_CARD_PAYMENT",
                                                TossResult.Declined.class),
                                        Arguments.of(
                                                base,
                                                HttpStatus.INTERNAL_SERVER_ERROR,
                                                "FAILED",
                                                TossResult.Unknown.class),
                                        Arguments.of(
                                                base,
                                                HttpStatus.OK,
                                                "DONE",
                                                TossResult.Success.class)));
    }

    @ParameterizedTest
    @MethodSource("cases")
    @DisplayName("[PAY-PG-01][PAY-PG-02][PAY-PG-03][PAY-PG-04] 각 PG의 승인 응답을 동일하게 분류한다")
    void classification(String base, HttpStatus status, String code, Class<?> expected) {
        var properties =
                new TossProperties(
                        base, "unit-test-key", Duration.ofSeconds(1), Duration.ofSeconds(2));
        var builder = TossClientConfiguration.configure(RestClient.builder(), properties);
        var server = MockRestServiceServer.bindTo(builder).build();
        String body =
                status == HttpStatus.OK
                        ? "{\"paymentKey\":\"pk\",\"orderId\":\"order\",\"status\":\"DONE\",\"totalAmount\":100}"
                        : "{\"code\":\"" + code + "\",\"message\":\"test\"}";
        server.expect(requestTo(base + "/v1/payments/confirm"))
                .andRespond(withStatus(status).contentType(MediaType.APPLICATION_JSON).body(body));
        assertThat(
                        new TossPaymentsClient(
                                        builder.build(),
                                        Duration.ofSeconds(3),
                                        new PgCircuit(CircuitBreaker.ofDefaults("pgTest")))
                                .confirm("pk", "order", 100, "key"))
                .isInstanceOf(expected);
        server.verify();
    }
}
