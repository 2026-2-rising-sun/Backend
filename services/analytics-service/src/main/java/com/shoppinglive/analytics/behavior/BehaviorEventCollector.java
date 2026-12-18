package com.shoppinglive.analytics.behavior;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.events.EventEnvelope;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/** 검사를 통과한 행동 기록을 Kafka로 보내고, 브로커가 모두 저장했다고 답할 때까지 기다린다. */
@Component
public class BehaviorEventCollector {
    static final String TOPIC = "analytics.behavior.v1";
    private static final Logger log = LoggerFactory.getLogger(BehaviorEventCollector.class);

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public BehaviorEventCollector(
            KafkaTemplate<String, String> kafkaTemplate, ObjectMapper objectMapper) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
    }

    /** 하나라도 저장을 확인하지 못하면 503이다. 화면이 같은 eventId로 다시 보내므로 이미 저장된 기록과 겹쳐도 된다. */
    public BehaviorEventResult collect(List<JsonNode> items, String memberId) {
        Instant receivedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        // 같은 요청 안의 같은 eventId 는 처음 것만 보낸다. 버린 사본도 형식은 맞으므로 accepted 로 센다.
        Map<String, String> messagesById = new LinkedHashMap<>();
        int rejected = 0;
        for (JsonNode item : items) {
            var event = BehaviorEventParser.parse(item, memberId, receivedAt);
            if (event.isEmpty()) {
                rejected++;
                continue;
            }
            messagesById.putIfAbsent(event.get().eventId(), serialize(event.get()));
        }
        send(messagesById);
        return new BehaviorEventResult(items.size() - rejected, rejected);
    }

    private void send(Map<String, String> messagesById) {
        try {
            CompletableFuture.allOf(
                            messagesById.entrySet().stream()
                                    .map(
                                            message ->
                                                    kafkaTemplate.send(
                                                            TOPIC,
                                                            message.getKey(),
                                                            message.getValue()))
                                    .toArray(CompletableFuture[]::new))
                    .join();
        } catch (KafkaException
                | org.apache.kafka.common.KafkaException
                | CompletionException failure) {
            log.warn("행동 기록 {}건의 저장을 확인하지 못했다", messagesById.size(), failure);
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "잠시 후 다시 시도해 주세요.");
        }
    }

    private String serialize(EventEnvelope<Map<String, Object>> event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("행동 기록을 직렬화할 수 없습니다: " + event.eventType(), e);
        }
    }
}
