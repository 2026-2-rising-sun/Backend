package com.shoppinglive.commercecore.coupon.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shoppinglive.commercecore.support.CommerceCoreSecurityTestSupport;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** 쿠폰 비교군을 10%로 켰을 때의 수령 API (ADR 0484). */
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:coupon_holdout_http;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
            "commercecore.coupons.holdout.percent=10"
        })
@AutoConfigureMockMvc
class CouponHoldoutHttpTest extends CommerceCoreSecurityTestSupport {
    // coupon-holdout-v1 에서 칸 번호 491 이라 10%(1000칸 미만)에서 비교군이다. MEMBER_A 는 7976 이라 나머지다.
    private static final String HOLDOUT_MEMBER = "00000000-0000-4000-8000-000000000000";
    private final String coupon = "33333333-3333-4333-8333-333333333336";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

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
                "비교군 쿠폰",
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

    @DisplayName("비교군 회원은 받을 쿠폰 목록이 비고 수령은 COUPON_NOT_ELIGIBLE 로 거절되며 이미 받은 쿠폰은 그대로 보인다")
    @Test
    void holdoutMemberCannotClaimButKeepsIssuedCoupons() throws Exception {
        mvc.perform(get("/v1/coupons").header("Authorization", bearer(HOLDOUT_MEMBER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get("/v1/coupons?size=101").header("Authorization", bearer(HOLDOUT_MEMBER)))
                .andExpect(status().isBadRequest());
        mvc.perform(
                        post("/v1/coupons/{id}/claims", coupon)
                                .header("Authorization", bearer(HOLDOUT_MEMBER)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("COUPON_NOT_ELIGIBLE"));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT issued_count FROM coupon_definition WHERE id=?",
                                Integer.class,
                                coupon))
                .isZero();

        jdbc.update(
                """
            INSERT INTO member_coupon(id,coupon_id,member_id,status,claimed_at)
            VALUES (?,?,?,'AVAILABLE',?)
            """,
                "44444444-4444-4444-8444-444444444445",
                coupon,
                HOLDOUT_MEMBER,
                Timestamp.from(Instant.now()));
        mvc.perform(get("/v1/me/coupons").header("Authorization", bearer(HOLDOUT_MEMBER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].couponId").value(coupon))
                .andExpect(jsonPath("$.data[0].status").value("AVAILABLE"));
    }

    @DisplayName("비교군이 아닌 회원은 비율을 켜도 쿠폰을 그대로 조회하고 받는다")
    @Test
    void restMemberIsUnaffected() throws Exception {
        mvc.perform(get("/v1/coupons").header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(coupon));
        mvc.perform(
                        post("/v1/coupons/{id}/claims", coupon)
                                .header("Authorization", bearer(MEMBER_A)))
                .andExpect(status().isCreated());
    }
}
