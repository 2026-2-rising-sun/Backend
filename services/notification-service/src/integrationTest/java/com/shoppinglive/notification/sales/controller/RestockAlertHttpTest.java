package com.shoppinglive.notification.sales.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shoppinglive.common.security.test.JwtTestTokens;
import com.shoppinglive.notification.sales.repository.RestockAlertRepository;
import com.shoppinglive.notification.security.NotificationSecuritySupport;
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
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(
        properties = {
            "spring.datasource.url=${NOTIFICATION_TEST_POSTGRES_URL:jdbc:h2:mem:restock_alert_http;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH}",
        })
@AutoConfigureMockMvc
@DisplayName("재입고 알림 신청 실제 HTTP 계약")
class RestockAlertHttpTest extends NotificationSecuritySupport {

    @Test
    @DisplayName("신청 상태와 목록은 토큰 본인 것만 보여주고 해제 후 사라진다")
    void readsOnlyOwnSubscriptions() throws Exception {
        register(SKU).andExpect(status().isCreated());
        alerts.register(JwtTestTokens.MEMBER_B, 888, PRODUCT);
        mvc.perform(get("/v1/restock-alerts/{id}", SKU).header("Authorization", userBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subscribed").value(true));
        mvc.perform(get("/v1/restock-alerts/888").header("Authorization", userBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subscribed").value(false));
        mvc.perform(
                        get("/v1/restock-alerts")
                                .param("memberId", JwtTestTokens.MEMBER_B)
                                .header("Authorization", userBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].targetId").value(SKU))
                .andExpect(jsonPath("$.data.items[0].productId").value(PRODUCT));
        mvc.perform(delete("/v1/restock-alerts/{id}", SKU).header("Authorization", userBearer()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/v1/restock-alerts/{id}", SKU).header("Authorization", userBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subscribed").value(false));
    }

    @Test
    @DisplayName("대상 ID 커서로 중복 없이 페이지를 넘기고 잘못된 입력과 비로그인을 거절한다")
    void paginatesAndValidatesQueries() throws Exception {
        alerts.register(JwtTestTokens.MEMBER_A, 1, PRODUCT);
        alerts.register(JwtTestTokens.MEMBER_A, 2, PRODUCT);
        mvc.perform(
                        get("/v1/restock-alerts")
                                .param("size", "1")
                                .header("Authorization", userBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].targetId").value(2))
                .andExpect(jsonPath("$.data.nextCursor").value("2"))
                .andExpect(jsonPath("$.data.hasNext").value(true));
        mvc.perform(
                        get("/v1/restock-alerts")
                                .param("size", "1")
                                .param("cursor", "2")
                                .header("Authorization", userBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].targetId").value(1))
                .andExpect(jsonPath("$.data.hasNext").value(false));
        for (String cursor : new String[] {"bad", "0", "-1", "999999999999999999999999"}) {
            mvc.perform(
                            get("/v1/restock-alerts")
                                    .param("cursor", cursor)
                                    .header("Authorization", userBearer()))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(
                        get("/v1/restock-alerts")
                                .param("size", "0")
                                .header("Authorization", userBearer()))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/v1/restock-alerts")).andExpect(status().isUnauthorized());
        mvc.perform(get("/v1/restock-alerts/1")).andExpect(status().isUnauthorized());
    }

    private static final long SKU = 505L;
    private static final long PRODUCT = 501L;

    @Autowired MockMvc mvc;
    @Autowired RestockAlertRepository alerts;
    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("[NOTI-RESTOCK-01] 같은 SKU를 두 번 신청해도 성공하고 신청은 하나만 남는다")
    void registeringTwiceKeepsOneAlert() throws Exception {
        register(SKU).andExpect(status().isCreated());
        register(SKU).andExpect(status().isCreated());

        assertThat(alerts.exists(JwtTestTokens.MEMBER_A, SKU)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM restock_alert", Integer.class))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("[NOTI-RESTOCK-02] 신청한 적이 없는 SKU를 해제해도 성공한다")
    void unregisteringWithoutRegistrationSucceeds() throws Exception {
        mvc.perform(delete("/v1/restock-alerts/{id}", SKU).header("Authorization", userBearer()))
                .andExpect(status().isNoContent());

        assertThat(alerts.exists(JwtTestTokens.MEMBER_A, SKU)).isFalse();
    }

    @Test
    @DisplayName("[NOTI-RESTOCK-03] skuId나 productId가 없거나 0 이하면 400")
    void rejectsInvalidRequest() throws Exception {
        mvc.perform(
                        post("/v1/restock-alerts")
                                .header("Authorization", userBearer())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isBadRequest());

        register(0).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("로그인하지 않으면 신청할 수 없다")
    void registrationRequiresLogin() throws Exception {
        mvc.perform(
                        post("/v1/restock-alerts")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"skuId\":505,\"productId\":501}"))
                .andExpect(status().isUnauthorized());
    }

    private ResultActions register(long skuId) throws Exception {
        return mvc.perform(
                post("/v1/restock-alerts")
                        .header("Authorization", userBearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"skuId\":" + skuId + ",\"productId\":" + PRODUCT + "}"));
    }

    @BeforeEach
    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM restock_alert");
    }
}
