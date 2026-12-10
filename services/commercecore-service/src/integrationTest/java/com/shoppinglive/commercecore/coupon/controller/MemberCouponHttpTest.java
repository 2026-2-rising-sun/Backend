package com.shoppinglive.commercecore.coupon.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.support.CommerceCoreSecurityTestSupport;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
        properties =
                "spring.datasource.url=jdbc:h2:mem:member_coupon_http;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class MemberCouponHttpTest extends CommerceCoreSecurityTestSupport {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    private final String coupon = "33333333-3333-4333-8333-333333333334";
    // coupon-holdout-v1 에서 칸 번호 491. 비율을 10%로 켜면 비교군이다.
    private static final String HOLDOUT_MEMBER = "00000000-0000-4000-8000-000000000000";

    @BeforeEach
    void coupon() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        jdbc.update(
                """
            INSERT INTO coupon_definition(id,seller_id,name,fixed_discount,issuance_limit,issued_count,starts_at,ends_at,expires_at,created_at)
            VALUES (?,?,?,100,2,0,?,?,?,?)
            """,
                coupon,
                SELLER,
                "회원 쿠폰",
                Timestamp.from(now.minusSeconds(60)),
                Timestamp.from(now.plusSeconds(3600)),
                Timestamp.from(now.plusSeconds(7200)),
                Timestamp.from(now));
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM member_coupon WHERE coupon_id=?", coupon);
        jdbc.update("DELETE FROM coupon_definition WHERE id=?", coupon);
    }

    @DisplayName("쿠폰 수령은 멱등하며 수령 내역은 본인에게만 노출한다")
    @Test
    void claimIsIdempotentAndReceiptIsOnlyVisibleToOwningMember() throws Exception {
        var first =
                mvc.perform(
                                post("/v1/coupons/{id}/claims", coupon)
                                        .header("Authorization", bearer(MEMBER_A)))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.data.status").value("AVAILABLE"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String id = mapper.readTree(first).at("/data/id").asText();
        mvc.perform(
                        post("/v1/coupons/{id}/claims", coupon)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id));
        mvc.perform(get("/v1/me/coupons").header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
        mvc.perform(get("/v1/me/coupons").header("Authorization", bearer(MEMBER_B)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT issued_count FROM coupon_definition WHERE id=?",
                                Integer.class,
                                coupon))
                .isEqualTo(1);
    }

    @DisplayName("수령 가능 쿠폰 조회와 수령은 인증된 USER 또는 SELLER만 허용한다")
    @Test
    void availableListAndClaimRequireAuthenticatedUserOrSeller() throws Exception {
        mvc.perform(get("/v1/coupons").header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(coupon));
        mvc.perform(get("/v1/coupons")).andExpect(status().isUnauthorized());
        mvc.perform(
                        get("/v1/coupons")
                                .header(
                                        "Authorization",
                                        "Bearer " + TOKENS.token(MEMBER_A, Set.of("SELLER"))))
                .andExpect(status().isOk());
        mvc.perform(
                        post("/v1/coupons/{id}/claims", coupon)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isCreated());
    }

    @DisplayName("비교군 비율 기본값 0에서는 비교군 칸의 회원도 쿠폰을 그대로 조회하고 받는다")
    @Test
    void holdoutIsOffByDefault() throws Exception {
        mvc.perform(get("/v1/coupons").header("Authorization", bearer(HOLDOUT_MEMBER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(coupon));
        mvc.perform(
                        post("/v1/coupons/{id}/claims", coupon)
                                .header("Authorization", bearer(HOLDOUT_MEMBER)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("AVAILABLE"));
    }

    @DisplayName("잘못된 페이지와 존재하지 않는 쿠폰을 거절한다")
    @Test
    void rejectsInvalidPagingAndMissingCoupon() throws Exception {
        mvc.perform(get("/v1/me/coupons?page=-1").header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/v1/coupons?size=101").header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isBadRequest());
        mvc.perform(
                        post("/v1/coupons/{id}/claims", "33333333-3333-4333-8333-333333333335")
                                .header("Authorization", bearer(MEMBER_A))
                                .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound());
    }
}
