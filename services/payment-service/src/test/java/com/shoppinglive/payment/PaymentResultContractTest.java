package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.payment.payment.event.PaymentApproved;
import com.shoppinglive.payment.payment.event.PaymentDeclined;
import com.shoppinglive.payment.payment.event.PaymentOutcomeUnknown;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 결과 반영이 outbox에 쓰는 것과 같은 팩터리로 봉투를 만들어 계약 검사 표본으로 남긴다(event-samples 검사가 읽는다). */
class PaymentResultContractTest {
    private static final String ORDER_REF = "OD-20261110-K7Q2M9XA";
    private static final Instant AT = Instant.parse("2026-11-10T05:02:11Z");

    @Test
    @DisplayName("[PAY-EVENT-01][PAY-EVENT-02] 승인 결과 봉투를 orderRef 키로 만들고 계약 검사 표본으로 저장한다")
    void writesPaymentResultSamples() throws Exception {
        assertThat(PaymentApproved.TOPIC).isEqualTo("payment.execution.results.v1");
        writeSample(
                "PaymentApproved",
                new PaymentApproved(1001L, ORDER_REF, 30000L, ORDER_REF + "-1", "TOSS", AT)
                        .envelope(AT.plusSeconds(1)));
        writeSample(
                "PaymentDeclined",
                new PaymentDeclined(
                                1001L,
                                ORDER_REF,
                                30000L,
                                ORDER_REF + "-1",
                                "TOSS",
                                "REJECT_CARD_PAYMENT",
                                AT)
                        .envelope());
        writeSample(
                "PaymentOutcomeUnknown",
                new PaymentOutcomeUnknown(1001L, ORDER_REF, 30000L, ORDER_REF + "-1", "TOSS", AT)
                        .envelope());
    }

    private static void writeSample(String eventType, EventEnvelope<?> event) throws Exception {
        assertThat(event.eventType()).isEqualTo(eventType);
        assertThat(event.aggregateId()).isEqualTo(ORDER_REF);

        // Boot 기본 ObjectMapper와 같게 날짜를 ISO 문자열로 쓴다
        ObjectMapper mapper =
                new ObjectMapper()
                        .findAndRegisterModules()
                        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        Path directory = Path.of("build/contract-samples");
        Files.createDirectories(directory);
        mapper.writeValue(
                directory.resolve(eventType + "-actual.json").toFile(),
                Map.of(
                        "contract",
                        "payment-execution-results.yaml",
                        "message",
                        eventType,
                        "payload",
                        event));
    }
}
