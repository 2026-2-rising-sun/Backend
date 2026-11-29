package com.shoppinglive.live.promotion.service;

import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.shoppinglive.common.security.test.JwtTestTokens;
import com.shoppinglive.live.broadcast.dto.BroadcastInput;
import com.shoppinglive.live.broadcast.service.BroadcastService;
import com.shoppinglive.live.security.LiveSecuritySupport;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
        properties = {
            "spring.datasource.driver-class-name=${LIVE_PROMOTION_TEST_DB_DRIVER:org.h2.Driver}",
            "spring.datasource.username=${LIVE_PROMOTION_TEST_DB_USER:sa}",
            "spring.datasource.password=${LIVE_PROMOTION_TEST_DB_PASSWORD:}",
            "spring.datasource.url=${LIVE_PROMOTION_TEST_POSTGRES_URL:jdbc:h2:mem:promotionhttptest;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH}"
        })
@AutoConfigureMockMvc
@DisplayName("프로모션 HTTP (생성 멱등, 공개 조회, 권한)")
class PromotionHttpTest extends LiveSecuritySupport {

    private static final String COUPON = "55555555-5555-4555-8555-555555555555";
    private static final WireMockServer commerce =
            new WireMockServer(
                    com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig()
                            .dynamicPort());

    static {
        commerce.start();
    }

    @DynamicPropertySource
    static void configureCommerce(DynamicPropertyRegistry properties) {
        properties.add("live.products.commercecore-url", commerce::baseUrl);
    }

    @AfterAll
    static void stopCommerce() {
        commerce.stop();
    }

    @BeforeEach
    void couponReady() {
        commerce.resetAll();
        commerce.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.get(
                                urlEqualTo("/v1/seller/coupons/" + COUPON))
                        .withHeader("Authorization", matching("Bearer .+"))
                        .willReturn(
                                okJson(
                                        "{\"success\":true,\"data\":{\"id\":\""
                                                + COUPON
                                                + "\",\"startsAt\":\"2000-01-01T00:00:00Z\",\"endsAt\":\"2099-01-01T00:00:00Z\",\"issuanceLimit\":10,\"issuedCount\":0}}")));
    }

    @Autowired MockMvc mvc;
    @Autowired BroadcastService broadcasts;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    private long idOf(String responseBody) throws Exception {
        return mapper.readTree(responseBody).at("/data/id").asLong();
    }

    private long liveBroadcast() {
        final String name = UUID.randomUUID().toString();
        final long id =
                broadcasts
                        .register(
                                JwtTestTokens.SELLER,
                                name,
                                new BroadcastInput(
                                        name,
                                        Instant.now(),
                                        "arn:aws:ivs:channel/" + name,
                                        "https://example.live-video.net/" + name))
                        .getId();
        jdbc.update(
                "UPDATE broadcast SET status = 'LIVE', started_at = CURRENT_TIMESTAMP WHERE id = ?",
                id);
        return id;
    }

    private String body(String type, String title, String durationLine) {
        return "{\"type\":\""
                + type
                + "\",\"title\":\""
                + title
                + "\",\"attributes\":{\"couponPolicyId\":\"55555555-5555-4555-8555-555555555555\"}"
                + durationLine
                + "}";
    }

    @DisplayName("생성 201 — 같은 키·같은 본문 재요청은 같은 id, 다른 본문은 409")
    @Test
    void createIsIdempotent() throws Exception {
        long broadcast = liveBroadcast();
        String key = UUID.randomUUID().toString();
        String payload = body("COUPON_DROP", "할인", ",\"durationSeconds\":300");

        long firstId =
                idOf(
                        mvc.perform(
                                        post("/v1/seller/broadcasts/{id}/promotions", broadcast)
                                                .header("Authorization", sellerBearer())
                                                .header("Idempotency-Key", key)
                                                .contentType("application/json")
                                                .content(payload))
                                .andExpect(status().isCreated())
                                .andExpect(jsonPath("$.data.status").value("READY"))
                                .andReturn()
                                .getResponse()
                                .getContentAsString());

        long replayedId =
                idOf(
                        mvc.perform(
                                        post("/v1/seller/broadcasts/{id}/promotions", broadcast)
                                                .header("Authorization", sellerBearer())
                                                .header("Idempotency-Key", key)
                                                .contentType("application/json")
                                                .content(payload))
                                .andExpect(status().isCreated())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        if (replayedId != firstId) {
            throw new AssertionError(
                    "replay should return same id, was " + replayedId + " vs " + firstId);
        }

        mvc.perform(
                        post("/v1/seller/broadcasts/{id}/promotions", broadcast)
                                .header("Authorization", sellerBearer())
                                .header("Idempotency-Key", key)
                                .contentType("application/json")
                                .content(body("TIME_DEAL", "다른 제목", ",\"durationSeconds\":300")))
                .andExpect(status().isConflict());
    }

    @DisplayName("잘못된 type 은 400, USER 토큰은 403")
    @Test
    void validationAndAuthorization() throws Exception {
        long broadcast = liveBroadcast();

        mvc.perform(
                        post("/v1/seller/broadcasts/{id}/promotions", broadcast)
                                .header("Authorization", sellerBearer())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType("application/json")
                                .content(body("lowercase", "제목", "")))
                .andExpect(status().isBadRequest());

        mvc.perform(
                        post("/v1/seller/broadcasts/{id}/promotions", broadcast)
                                .header("Authorization", userBearer())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType("application/json")
                                .content(body("COUPON_DROP", "제목", "")))
                .andExpect(status().isForbidden());
    }

    @DisplayName("공개 조회는 비회원도 200, OPEN 만 노출")
    @Test
    void publicListShowsOnlyOpen() throws Exception {
        long broadcast = liveBroadcast();
        String payload = body("COUPON_DROP", "할인", "");
        long promotionId =
                idOf(
                        mvc.perform(
                                        post("/v1/seller/broadcasts/{id}/promotions", broadcast)
                                                .header("Authorization", sellerBearer())
                                                .header(
                                                        "Idempotency-Key",
                                                        UUID.randomUUID().toString())
                                                .contentType("application/json")
                                                .content(payload))
                                .andReturn()
                                .getResponse()
                                .getContentAsString());

        // READY 는 공개 조회에 안 보인다
        mvc.perform(get("/v1/broadcasts/{id}/promotions", broadcast))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data.length()").value(0));

        mvc.perform(
                        post(
                                        "/v1/seller/broadcasts/{id}/promotions/{promotionId}/open",
                                        broadcast,
                                        promotionId)
                                .header("Authorization", sellerBearer()))
                .andExpect(status().isOk());

        mvc.perform(get("/v1/broadcasts/{id}/promotions", broadcast))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(promotionId));

        mvc.perform(
                        post(
                                        "/v1/seller/broadcasts/{id}/promotions/{promotionId}/close",
                                        broadcast,
                                        promotionId)
                                .header("Authorization", sellerBearer()))
                .andExpect(status().isOk());

        mvc.perform(get("/v1/broadcasts/{id}/promotions", broadcast))
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    private long couponEvent(long broadcast) throws Exception {
        return idOf(
                mvc.perform(
                                post("/v1/seller/broadcasts/{id}/promotions", broadcast)
                                        .header("Authorization", sellerBearer())
                                        .header("Idempotency-Key", UUID.randomUUID().toString())
                                        .contentType("application/json")
                                        .content(body("COUPON_DROP", "쿠폰 이벤트", "")))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());
    }

    @Test
    @DisplayName("쿠폰 UUID가 잘못됐거나 다른 판매자의 쿠폰이면 이벤트 생성을 거절한다")
    void rejectsInvalidOrUnownedCoupon() throws Exception {
        long broadcast = liveBroadcast();
        mvc.perform(
                        post("/v1/seller/broadcasts/{id}/promotions", broadcast)
                                .header("Authorization", sellerBearer())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType("application/json")
                                .content(body("COUPON_DROP", "잘못된 쿠폰", "").replace(COUPON, "7")))
                .andExpect(status().isBadRequest());
        commerce.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.get(
                                urlEqualTo("/v1/seller/coupons/" + COUPON))
                        .willReturn(
                                com.github.tomakehurst.wiremock.client.WireMock.aResponse()
                                        .withStatus(403)));
        mvc.perform(
                        post("/v1/seller/broadcasts/{id}/promotions", broadcast)
                                .header("Authorization", sellerBearer())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType("application/json")
                                .content(body("COUPON_DROP", "다른 판매자 쿠폰", "")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("기존 쿠폰 기간 전에는 준비할 수 있지만 열 수 없고 소진 쿠폰도 열 수 없다")
    void checksCouponPeriodAndStockOnlyWhenOpening() throws Exception {
        long broadcast = liveBroadcast();
        for (String data :
                java.util.List.of(
                        "{\"startsAt\":\"2099-01-01T00:00:00Z\",\"endsAt\":\"2099-02-01T00:00:00Z\",\"issuanceLimit\":10,\"issuedCount\":0}",
                        "{\"startsAt\":\"2000-01-01T00:00:00Z\",\"endsAt\":\"2099-01-01T00:00:00Z\",\"issuanceLimit\":10,\"issuedCount\":10}",
                        "{\"startsAt\":\"2000-01-01T00:00:00Z\",\"endsAt\":\"2001-01-01T00:00:00Z\",\"issuanceLimit\":10,\"issuedCount\":0}")) {
            commerce.stubFor(
                    com.github.tomakehurst.wiremock.client.WireMock.get(
                                    urlEqualTo("/v1/seller/coupons/" + COUPON))
                            .willReturn(okJson("{\"success\":true,\"data\":" + data + "}")));
            long event = couponEvent(broadcast);
            mvc.perform(
                            post(
                                            "/v1/seller/broadcasts/{id}/promotions/{event}/open",
                                            broadcast,
                                            event)
                                    .header("Authorization", sellerBearer()))
                    .andExpect(status().isConflict());
        }
    }

    @Test
    @DisplayName("열린 방송 이벤트에서만 쿠폰을 발급하고 기존 발급 결과·기간·소진 오류를 유지하며 새 발급만 기록한다")
    void claimsOnlyOpenEventsAndPreservesCommercePolicy() throws Exception {
        long broadcast = liveBroadcast();
        long event = couponEvent(broadcast);
        String path = "/v1/broadcasts/" + broadcast + "/promotions/" + event + "/claims";
        mvc.perform(post(path).header("Authorization", userBearer()))
                .andExpect(status().isConflict());
        mvc.perform(
                        post("/v1/seller/broadcasts/{id}/promotions/{event}/open", broadcast, event)
                                .header("Authorization", sellerBearer()))
                .andExpect(status().isOk());
        String upstreamPath = "/v1/coupons/" + COUPON + "/claims";
        commerce.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlEqualTo(upstreamPath))
                        .withHeader("Authorization", matching("Bearer .+"))
                        .willReturn(
                                com.github.tomakehurst.wiremock.client.WireMock.aResponse()
                                        .withStatus(201)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"success\":true,\"data\":{\"id\":\"member-coupon\",\"couponId\":\""
                                                        + COUPON
                                                        + "\"}}")));
        mvc.perform(post(path).header("Authorization", userBearer()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.couponId").value(COUPON));
        // 새 발급만 서버 확인 쿠폰 발급으로 기록한다. 브라우저 식별자는 없고 회원 ID만 남는다.
        assertThat(
                        jdbc.queryForMap(
                                "SELECT viewer_id, member_id, broadcast_id FROM broadcast_interaction"
                                        + " WHERE promotion_id = ? AND type = 'PROMOTION_CLAIM'",
                                event))
                .containsEntry("viewer_id", null)
                .containsEntry("member_id", JwtTestTokens.MEMBER_A)
                .containsEntry("broadcast_id", broadcast);
        commerce.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlEqualTo(upstreamPath))
                        .willReturn(
                                okJson("{\"success\":true,\"data\":{\"id\":\"member-coupon\"}}")));
        mvc.perform(post(path).header("Authorization", userBearer())).andExpect(status().isOk());
        commerce.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.get(
                                urlEqualTo("/v1/seller/coupons/" + COUPON))
                        .willReturn(
                                com.github.tomakehurst.wiremock.client.WireMock.aResponse()
                                        .withStatus(503)));
        mvc.perform(
                        post("/v1/seller/broadcasts/{id}/promotions/{event}/open", broadcast, event)
                                .header("Authorization", sellerBearer()))
                .andExpect(status().isOk());
        commerce.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlEqualTo(upstreamPath))
                        .willReturn(
                                com.github.tomakehurst.wiremock.client.WireMock.aResponse()
                                        .withStatus(409)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"error\":{\"message\":\"발급 수량을 초과했습니다.\"}}")));
        mvc.perform(post(path).header("Authorization", userBearer()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.message").value("발급 수량을 초과했습니다."));
        commerce.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlEqualTo(upstreamPath))
                        .willReturn(
                                com.github.tomakehurst.wiremock.client.WireMock.aResponse()
                                        .withStatus(503)));
        mvc.perform(post(path).header("Authorization", userBearer()))
                .andExpect(status().isServiceUnavailable());
        commerce.verify(
                4,
                com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor(
                        urlEqualTo(upstreamPath)));
        jdbc.update(
                "UPDATE broadcast_promotion SET closes_at = TIMESTAMP '2000-01-01 00:00:00' WHERE id=?",
                event);
        mvc.perform(post(path).header("Authorization", userBearer()))
                .andExpect(status().isConflict());
        jdbc.update("UPDATE broadcast SET status='ENDED' WHERE id=?", broadcast);
        mvc.perform(post(path).header("Authorization", userBearer()))
                .andExpect(status().isConflict());
        mvc.perform(post(path)).andExpect(status().isUnauthorized());
        // 기존 발급 결과(200)와 실패 응답은 발급 기록을 늘리지 않는다.
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM broadcast_interaction WHERE promotion_id = ?",
                                Integer.class,
                                event))
                .isEqualTo(1);
    }
}
