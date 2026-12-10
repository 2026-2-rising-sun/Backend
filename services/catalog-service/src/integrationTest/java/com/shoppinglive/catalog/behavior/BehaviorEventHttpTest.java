package com.shoppinglive.catalog.behavior;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shoppinglive.catalog.security.CatalogSecuritySupport;
import com.shoppinglive.common.security.test.JwtTestTokens;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(
        properties =
                "spring.datasource.url=jdbc:h2:mem:behavior_events;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE")
@AutoConfigureMockMvc
@DisplayName("행동 기록 수집 HTTP")
class BehaviorEventHttpTest extends CatalogSecuritySupport {
    private static final String PATH = "/v1/behavior-events";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clearOutbox() {
        jdbc.update("DELETE FROM event_outbox");
    }

    private ObjectNode pageView() {
        return mapper.createObjectNode()
                .put("eventId", UUID.randomUUID().toString())
                .put("eventType", "PAGE_VIEW")
                .put("occurredAt", Instant.now().toString())
                .put("visitorId", "0f6d1c3e-2a4b-4e8f-b1c2-5d6e7f8a9b0c")
                .put("sessionId", "c3a1e2d4-5b6f-4a7c-8d9e-0f1a2b3c4d5e")
                .put("screen", "HOME");
    }

    private String body(JsonNode... events) {
        ObjectNode body = mapper.createObjectNode();
        body.putArray("events").addAll(List.of(events));
        return body.toString();
    }

    private ResultActions send(String body, String bearer) throws Exception {
        var request = post(PATH).contentType(MediaType.APPLICATION_JSON).content(body);
        if (bearer != null) request.header("Authorization", bearer);
        return mvc.perform(request);
    }

    private List<String> storedMemberIds() throws Exception {
        return jdbc
                .queryForList("SELECT payload FROM event_outbox ORDER BY id", String.class)
                .stream()
                .map(payload -> readMemberId(payload))
                .toList();
    }

    private String readMemberId(String payload) {
        try {
            JsonNode memberId = mapper.readTree(payload).path("payload").path("memberId");
            return memberId.isNull() ? null : memberId.asText();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("비회원 묶음은 202로 받고 틀린 항목만 rejected로 센다")
    void acceptsAnonymousBatchAndCountsRejectedItems() throws Exception {
        send(
                        body(
                                pageView(),
                                pageView().put("screen", "SELLER"),
                                pageView().put("eventType", "UNKNOWN"),
                                mapper.getNodeFactory().textNode("not-an-object")),
                        null)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.accepted").value(1))
                .andExpect(jsonPath("$.data.rejected").value(3));

        assertThat(storedMemberIds()).containsExactly((String) null);
    }

    @Test
    @DisplayName("같은 eventId를 두 번 보내도 한 행만 남고 두 번째도 accepted로 센다")
    void storesSameEventIdOnce() throws Exception {
        ObjectNode event = pageView();
        send(body(event, event), null)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.accepted").value(2))
                .andExpect(jsonPath("$.data.rejected").value(0));
        send(body(event), null)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.accepted").value(1));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_outbox", Integer.class))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("유효한 토큰이면 토큰의 회원 ID를 붙이고 본문의 memberId는 무시한다")
    void takesMemberIdFromTokenNotBody() throws Exception {
        ObjectNode spoofed = pageView().put("memberId", JwtTestTokens.MEMBER_B);
        send(body(spoofed), userBearer()).andExpect(status().isAccepted());
        send(body(pageView().put("memberId", JwtTestTokens.MEMBER_B)), null)
                .andExpect(status().isAccepted());

        assertThat(storedMemberIds()).containsExactly(JwtTestTokens.MEMBER_A, null);
    }

    @Test
    @DisplayName("틀리거나 만료된 토큰은 401이고 저장하지 않는다")
    void rejectsInvalidOrExpiredToken() throws Exception {
        String expired =
                "Bearer "
                        + TOKENS.sign(
                                TOKENS.claims(JwtTestTokens.MEMBER_A, Set.of("USER"))
                                        .issueTime(Date.from(Instant.now().minusSeconds(600)))
                                        .expirationTime(Date.from(Instant.now().minusSeconds(300)))
                                        .build());
        send(body(pageView()), "Bearer invalid")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        send(body(pageView()), expired).andExpect(status().isUnauthorized());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_outbox", Integer.class))
                .isZero();
    }

    @Test
    @DisplayName("본문 형식이 틀리거나 50건 또는 64KB를 넘으면 400이고 저장하지 않는다")
    void rejectsMalformedOrOversizedBody() throws Exception {
        for (String malformed :
                List.of("{", "[]", "{}", "{\"events\":{}}", "", "{\"events\":[]} xyz")) {
            send(malformed, null)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        }

        JsonNode[] fiftyOne = new JsonNode[51];
        for (int i = 0; i < fiftyOne.length; i++) fiftyOne[i] = pageView();
        send(body(fiftyOne), null).andExpect(status().isBadRequest());
        send(body(java.util.Arrays.copyOf(fiftyOne, 50)), null)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.accepted").value(50));
        jdbc.update("DELETE FROM event_outbox");

        ObjectNode large = mapper.createObjectNode();
        ArrayNode events = large.putArray("events");
        events.add(pageView().put("padding", "x".repeat(BehaviorEventController.MAX_BODY_BYTES)));
        send(large.toString(), null).andExpect(status().isBadRequest());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_outbox", Integer.class))
                .isZero();
    }

    @Test
    @DisplayName("JSON 이 아닌 형식(text/plain)으로 보내면 415이고 저장하지 않는다")
    void rejectsNonJsonContentType() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.TEXT_PLAIN).content(body(pageView())))
                .andExpect(status().isUnsupportedMediaType());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_outbox", Integer.class))
                .isZero();
    }
}
