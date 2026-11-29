package com.shoppinglive.live.analytics.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shoppinglive.common.security.test.JwtTestTokens;
import com.shoppinglive.live.broadcast.dto.BroadcastInput;
import com.shoppinglive.live.broadcast.service.BroadcastService;
import com.shoppinglive.live.security.LiveSecuritySupport;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("방송 상호작용 수집 API")
class InteractionHttpTest extends LiveSecuritySupport {
    private static final long PRODUCT = 9101L;

    @Autowired MockMvc mvc;
    @Autowired BroadcastService broadcasts;
    @Autowired JdbcTemplate jdbc;

    private long broadcast(String status) {
        String name = UUID.randomUUID().toString();
        long id =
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
        jdbc.update("UPDATE broadcast SET status = ? WHERE id = ?", status, id);
        return id;
    }

    private void linkProduct(long broadcastId, long productId) {
        jdbc.update(
                """
                INSERT INTO broadcast_product (broadcast_id, product_id, sales_id, position, created_at, updated_at)
                VALUES (?, ?, ?, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """,
                broadcastId,
                productId,
                productId);
    }

    private long promotion(long broadcastId) {
        jdbc.update(
                """
                INSERT INTO broadcast_promotion (broadcast_id, request_key, fingerprint, type, title, attributes,
                    status, version, created_at, updated_at)
                VALUES (?, ?, 'fp', 'ANNOUNCEMENT', '공지', '{}', 'OPEN', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """,
                broadcastId,
                UUID.randomUUID().toString());
        return jdbc.queryForObject(
                "SELECT MAX(id) FROM broadcast_promotion WHERE broadcast_id = ?",
                Long.class,
                broadcastId);
    }

    private MockHttpServletRequestBuilder interaction(long broadcastId, String body) {
        return post("/v1/broadcasts/{id}/interactions", broadcastId)
                .contentType("application/json")
                .content(body);
    }

    private static String body(UUID viewer, String type, Long productId, Long promotionId) {
        return "{\"viewerId\":\""
                + viewer
                + "\",\"type\":\""
                + type
                + "\",\"productId\":"
                + productId
                + ",\"promotionId\":"
                + promotionId
                + "}";
    }

    private Map<String, Object> onlyRow(long broadcastId) {
        return jdbc.queryForMap(
                "SELECT viewer_id, member_id, type, product_id, promotion_id, occurred_at"
                        + " FROM broadcast_interaction WHERE broadcast_id = ?",
                broadcastId);
    }

    @Test
    @DisplayName("비로그인 상품 노출은 회원 없이, 로그인 클릭은 토큰의 회원 ID로 202 기록하고 잘못된 토큰은 401이다")
    void recordsAnonymousAndMemberInteractions() throws Exception {
        long anonymous = broadcast("LIVE");
        linkProduct(anonymous, PRODUCT);
        UUID viewer = UUID.randomUUID();
        mvc.perform(interaction(anonymous, body(viewer, "PRODUCT_IMPRESSION", PRODUCT, null)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.success").value(true));
        var row = onlyRow(anonymous);
        assertThat(row.get("viewer_id")).isEqualTo(viewer);
        assertThat(row.get("member_id")).isNull();
        assertThat(row.get("type")).isEqualTo("PRODUCT_IMPRESSION");
        assertThat(row.get("product_id")).isEqualTo(PRODUCT);
        assertThat(row.get("promotion_id")).isNull();
        assertThat(row.get("occurred_at")).isNotNull();

        long member = broadcast("LIVE");
        linkProduct(member, PRODUCT);
        mvc.perform(
                        interaction(member, body(viewer, "PRODUCT_BUY_CLICK", PRODUCT, null))
                                .header("Authorization", userBearer()))
                .andExpect(status().isAccepted());
        assertThat(onlyRow(member).get("member_id")).isEqualTo(JwtTestTokens.MEMBER_A);

        long promoted = broadcast("PREPARING");
        long promotionId = promotion(promoted);
        mvc.perform(interaction(promoted, body(viewer, "PROMOTION_CLOSE", null, promotionId)))
                .andExpect(status().isAccepted());
        assertThat(onlyRow(promoted).get("promotion_id")).isEqualTo(promotionId);

        mvc.perform(
                        interaction(member, body(viewer, "PRODUCT_DETAIL_CLICK", PRODUCT, null))
                                .header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM broadcast_interaction WHERE broadcast_id = ?",
                                Integer.class,
                                member))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("예정·종료 방송의 상품 노출·클릭은 202 로 접수만 하고 저장하지 않으며 방송 행동 기록은 남긴다")
    void storesProductInteractionsOnlyWhileLive() throws Exception {
        UUID viewer = UUID.randomUUID();
        for (String broadcastStatus : new String[] {"PREPARING", "ENDED"}) {
            long id = broadcast(broadcastStatus);
            linkProduct(id, PRODUCT);
            for (String type :
                    new String[] {
                        "PRODUCT_IMPRESSION", "PRODUCT_DETAIL_CLICK", "PRODUCT_BUY_CLICK"
                    }) {
                mvc.perform(
                                interaction(id, body(viewer, type, PRODUCT, null))
                                        .header("Authorization", userBearer()))
                        .andExpect(status().isAccepted())
                        .andExpect(jsonPath("$.success").value(true));
            }
            // 저장하지 않아도 입력 검증은 같다.
            mvc.perform(interaction(id, body(viewer, "PRODUCT_DETAIL_CLICK", 9999L, null)))
                    .andExpect(status().isNotFound());
            for (String type : new String[] {"BROADCAST_ENTER", "SHARE", "ALERT_SUBSCRIBE"}) {
                mvc.perform(
                                interaction(id, body(viewer, type, null, null))
                                        .header("Authorization", userBearer()))
                        .andExpect(status().isAccepted());
            }

            assertThat(
                            jdbc.queryForList(
                                    "SELECT type FROM broadcast_interaction WHERE broadcast_id = ?"
                                            + " ORDER BY id",
                                    String.class,
                                    id))
                    .containsExactly("BROADCAST_ENTER", "SHARE", "ALERT_SUBSCRIBE");
        }
    }

    @Test
    @DisplayName("입장·공유는 대상 없이 받고 알림 설정은 로그인 회원만 남긴다")
    void recordsBroadcastLevelActions() throws Exception {
        long id = broadcast("LIVE");
        linkProduct(id, PRODUCT);
        long promotionId = promotion(id);
        UUID viewer = UUID.randomUUID();

        for (String type : new String[] {"BROADCAST_ENTER", "SHARE"}) {
            mvc.perform(interaction(id, body(viewer, type, null, null)))
                    .andExpect(status().isAccepted());
        }
        for (String type : new String[] {"ALERT_SUBSCRIBE", "ALERT_UNSUBSCRIBE"}) {
            mvc.perform(interaction(id, body(viewer, type, null, null)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
            mvc.perform(
                            interaction(id, body(viewer, type, null, null))
                                    .header("Authorization", userBearer()))
                    .andExpect(status().isAccepted());
        }
        for (String type : new String[] {"BROADCAST_ENTER", "SHARE", "ALERT_SUBSCRIBE"}) {
            mvc.perform(
                            interaction(id, body(viewer, type, PRODUCT, null))
                                    .header("Authorization", userBearer()))
                    .andExpect(status().isBadRequest());
            mvc.perform(
                            interaction(id, body(viewer, type, null, promotionId))
                                    .header("Authorization", userBearer()))
                    .andExpect(status().isBadRequest());
        }

        assertThat(
                        jdbc.queryForList(
                                "SELECT type FROM broadcast_interaction WHERE broadcast_id = ? ORDER BY id",
                                String.class,
                                id))
                .containsExactly(
                        "BROADCAST_ENTER", "SHARE", "ALERT_SUBSCRIBE", "ALERT_UNSUBSCRIBE");
    }

    @Test
    @DisplayName("방송에 속하지 않은 상품·프로모션, 서버 전용 쿠폰 발급 유형, 잘못된 입력은 기록하지 않는다")
    void rejectsInvalidInteractions() throws Exception {
        long id = broadcast("LIVE");
        linkProduct(id, PRODUCT);
        long otherPromotion = promotion(broadcast("LIVE"));
        UUID viewer = UUID.randomUUID();

        mvc.perform(interaction(id, body(viewer, "PRODUCT_DETAIL_CLICK", 9999L, null)))
                .andExpect(status().isNotFound());
        mvc.perform(interaction(id, body(viewer, "PROMOTION_CLICK", null, otherPromotion)))
                .andExpect(status().isNotFound());
        mvc.perform(interaction(id, body(viewer, "PRODUCT_IMPRESSION", null, null)))
                .andExpect(status().isBadRequest());
        mvc.perform(interaction(id, body(viewer, "PROMOTION_IMPRESSION", PRODUCT, null)))
                .andExpect(status().isBadRequest());
        mvc.perform(interaction(id, body(viewer, "PROMOTION_CLAIM", null, otherPromotion)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        mvc.perform(interaction(id, body(viewer, "PAGE_VIEW", PRODUCT, null)))
                .andExpect(status().isBadRequest());
        mvc.perform(
                        interaction(
                                id,
                                "{\"type\":\"PRODUCT_IMPRESSION\",\"productId\":" + PRODUCT + "}"))
                .andExpect(status().isBadRequest());
        mvc.perform(interaction(Long.MAX_VALUE, body(viewer, "PRODUCT_IMPRESSION", PRODUCT, null)))
                .andExpect(status().isNotFound());

        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM broadcast_interaction WHERE broadcast_id = ?",
                                Integer.class,
                                id))
                .isZero();
    }
}
