package com.shoppinglive.live.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.shoppinglive.common.security.test.JwtTestTokens;
import com.shoppinglive.live.broadcast.dto.BroadcastInput;
import com.shoppinglive.live.broadcast.repository.BroadcastRepository;
import com.shoppinglive.live.broadcast.service.BroadcastService;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class LiveAuthorizationTest extends LiveSecuritySupport {
    @Autowired MockMvc mvc;
    @Autowired BroadcastRepository repository;
    @Autowired BroadcastService broadcasts;
    @Autowired ApplicationContext context;

    @DisplayName("모든 판매자 메서드는 변경 전에 검증된 판매자 권한을 요구한다")
    @Test
    void everySellerMethodRequiresVerifiedSellerBeforeMutation() throws Exception {
        long before = repository.count();
        for (String route :
                List.of(
                        "GET /v1/seller/broadcasts",
                        "GET /v1/seller/broadcasts/1",
                        "POST /v1/seller/broadcasts",
                        "PATCH /v1/seller/broadcasts/1",
                        "POST /v1/seller/broadcasts/1/start",
                        "POST /v1/seller/broadcasts/1/end",
                        "GET /v1/seller/analytics/broadcasts",
                        "GET /v1/seller/analytics/broadcasts/1",
                        "GET /v1/seller/analytics/insights",
                        "GET /v1/seller/broadcasts/1/products",
                        "POST /v1/seller/broadcasts/1/products",
                        "PUT /v1/seller/broadcasts/1/products/order",
                        "DELETE /v1/seller/broadcasts/1/products/1",
                        "GET /v1/seller/broadcasts/1/promotions",
                        "POST /v1/seller/broadcasts/1/promotions",
                        "POST /v1/seller/broadcasts/1/promotions/1/open",
                        "POST /v1/seller/broadcasts/1/promotions/1/close")) {
            String[] parts = route.split(" ");
            mvc.perform(
                            request(
                                            HttpMethod.valueOf(parts[0]),
                                            parts[1].replace("/seller/", "/admin/"))
                                    .header("Authorization", sellerBearer()))
                    .andExpect(status().isForbidden());
            mvc.perform(request(HttpMethod.valueOf(parts[0]), parts[1]))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
            mvc.perform(
                            request(HttpMethod.valueOf(parts[0]), parts[1])
                                    .header("Authorization", userBearer()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        }
        assertThat(repository.count()).isEqualTo(before);
        mvc.perform(get("/v1/seller/broadcasts").header("Authorization", sellerBearer()))
                .andExpect(status().isOk());
    }

    @DisplayName("세션 폐기·검증 장애가 익명 방송 조회를 막지 않는다")
    @Test
    void sessionRevocationAndAuthorityOutageDoNotDisableAnonymousBroadcasts() throws Exception {
        String token = sellerBearer();
        mvc.perform(get("/v1/seller/broadcasts").header("Authorization", token))
                .andExpect(status().isOk());
        accessSessions.revoke();
        mvc.perform(get("/v1/seller/broadcasts").header("Authorization", token))
                .andExpect(status().isUnauthorized());
        accessSessions.fail();
        mvc.perform(get("/v1/seller/broadcasts").header("Authorization", token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(header().doesNotExist("WWW-Authenticate"));
        mvc.perform(get("/v1/broadcasts")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
    }

    @DisplayName("공개 방송 조회와 최소 probe는 익명 접근을 허용한다")
    @Test
    void anonymousPublicQueriesAndMinimalProbesRemainAvailable() throws Exception {
        var broadcast =
                broadcasts.register(
                        JwtTestTokens.SELLER,
                        UUID.randomUUID().toString(),
                        new BroadcastInput(
                                "Public auth fixture",
                                Instant.now().plusSeconds(600),
                                "arn:aws:ivs:ap-northeast-2:1:channel/auth",
                                "https://example.com/live.m3u8"));
        for (String path :
                List.of(
                        "/v1/broadcasts",
                        "/v1/broadcasts/" + broadcast.getId(),
                        "/v1/broadcasts/" + broadcast.getId() + "/products",
                        "/actuator/health/liveness",
                        "/actuator/health/readiness")) {
            mvc.perform(get(path)).andExpect(status().isOk());
        }
        for (String path :
                List.of(
                        "/actuator/health",
                        "/actuator/info",
                        "/actuator/env",
                        "/v1/internal/anything")) {
            mvc.perform(get(path).header("Authorization", sellerBearer()))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post("/v1/broadcasts").header("Authorization", sellerBearer()))
                .andExpect(status().isForbidden());
    }

    @DisplayName("잘못된 JWT·헤더·서비스 키로 판매자 권한을 얻을 수 없다")
    @Test
    void invalidJwtHeadersAndServiceKeysCannotGrantSeller() throws Exception {
        for (String token :
                List.of(
                        "bad",
                        new JwtTestTokens().token(JwtTestTokens.SELLER, Set.of("SELLER")),
                        TOKENS.sign(
                                TOKENS.claims(JwtTestTokens.SELLER, Set.of("SELLER"))
                                        .expirationTime(Date.from(Instant.now().minusSeconds(120)))
                                        .build()),
                        TOKENS.sign(
                                TOKENS.claims(JwtTestTokens.SELLER, Set.of("SELLER"))
                                        .issuer("other")
                                        .build()),
                        TOKENS.sign(
                                TOKENS.claims(JwtTestTokens.SELLER, Set.of("SELLER"))
                                        .audience("other")
                                        .build()))) {
            mvc.perform(get("/v1/seller/broadcasts").header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(
                        post("/v1/seller/broadcasts")
                                .header(
                                        "X-Service-Token",
                                        "test-live-service-credential-000000000001"))
                .andExpect(status().isUnauthorized());
        mvc.perform(
                        post("/v1/seller/broadcasts")
                                .header("X-Member-Id", JwtTestTokens.SELLER)
                                .header("X-Roles", "SELLER"))
                .andExpect(status().isUnauthorized());
    }

    @DisplayName("readiness 장애는 인증 없이 503으로 응답한다")
    @Test
    void readinessFailureIs503AndDoesNotRequireAuthentication() throws Exception {
        try {
            AvailabilityChangeEvent.publish(context, ReadinessState.REFUSING_TRAFFIC);
            mvc.perform(get("/actuator/health/readiness"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.components").doesNotExist());
            mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        } finally {
            AvailabilityChangeEvent.publish(context, ReadinessState.ACCEPTING_TRAFFIC);
        }
    }
}
