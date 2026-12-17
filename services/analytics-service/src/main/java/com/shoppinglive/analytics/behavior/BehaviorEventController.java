package com.shoppinglive.analytics.behavior;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.security.AuthenticatedUser;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 구매자 화면의 행동 기록(방문, 상품 상세 조회, 구매 클릭)을 묶음으로 받는다. 비회원도 보낼 수 있고, 유효한 토큰이 있으면 그 회원 ID 를 붙인다. 틀린 항목만 버리고
 * 나머지는 Kafka로 보낸다.
 */
@RestController
public class BehaviorEventController {
    static final int MAX_EVENTS = 50;
    static final int MAX_BODY_BYTES = 64 * 1024;

    private final BehaviorEventCollector collector;
    private final ObjectMapper objectMapper;

    public BehaviorEventController(BehaviorEventCollector collector, ObjectMapper objectMapper) {
        this.collector = collector;
        this.objectMapper = objectMapper;
    }

    // JSON 만 받는다. text/plain 처럼 CORS 사전 확인 없이 다른 사이트에서 보낼 수 있는 형식은 415 로 막는다.
    @PostMapping(value = "/v1/behavior-events", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<BehaviorEventResult> collect(
            InputStream body, @AuthenticationPrincipal AuthenticatedUser member)
            throws IOException {
        // 크기 상한을 넘는 본문을 끝까지 메모리에 올리지 않도록 상한 + 1 바이트까지만 읽는다.
        byte[] bytes = body.readNBytes(MAX_BODY_BYTES + 1);
        if (bytes.length > MAX_BODY_BYTES) throw invalid("본문은 64KB 이하여야 합니다.");
        JsonNode events = readEvents(bytes);
        if (events.size() > MAX_EVENTS) throw invalid("events 는 한 번에 50건 이하여야 합니다.");

        List<JsonNode> items = new ArrayList<>(events.size());
        events.forEach(items::add);
        String memberId = member != null ? member.memberId() : null;
        return ApiResponse.ok(collector.collect(items, memberId));
    }

    private JsonNode readEvents(byte[] bytes) {
        JsonNode root;
        try {
            // JSON 뒤에 다른 글자가 붙은 본문도 형식 오류로 본다.
            root =
                    objectMapper
                            .reader()
                            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                            .readTree(bytes);
        } catch (IOException malformed) {
            throw invalid("본문이 JSON 형식이 아닙니다.");
        }
        JsonNode events = root == null ? null : root.get("events");
        if (events == null || !events.isArray()) throw invalid("본문에 events 배열이 필요합니다.");
        return events;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.INVALID_REQUEST, message);
    }
}
