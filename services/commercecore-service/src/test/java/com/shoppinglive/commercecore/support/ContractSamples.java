package com.shoppinglive.commercecore.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.outbox.EventOutbox;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.mockito.ArgumentCaptor;

/** outbox에 저장하려던 봉투를 그대로 직렬화해 이벤트 계약 검사 표본으로 남긴다(CI의 event-samples 검사가 읽는다). */
public final class ContractSamples {
    // Boot 기본 ObjectMapper와 같게 날짜를 ISO 문자열로 쓴다.
    private static final ObjectMapper MAPPER =
            new ObjectMapper()
                    .findAndRegisterModules()
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private ContractSamples() {}

    /** 목 outbox가 받은 봉투를 모두 표본으로 쓰고, 기대한 이벤트 종류가 빠지지 않았는지 확인한다. */
    public static void write(
            EventOutbox outbox, String topic, String contract, String... expectedEventTypes)
            throws Exception {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<EventEnvelope<?>> captor = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox, atLeastOnce()).storeEvent(eq(topic), captor.capture());
        assertThat(captor.getAllValues())
                .extracting(EventEnvelope::eventType)
                .containsExactlyInAnyOrder(expectedEventTypes);

        Path directory = Path.of("build/contract-samples");
        Files.createDirectories(directory);
        for (EventEnvelope<?> event : captor.getAllValues()) {
            MAPPER.writeValue(
                    directory.resolve(event.eventType() + "-actual.json").toFile(),
                    Map.of("contract", contract, "message", event.eventType(), "payload", event));
        }
    }
}
