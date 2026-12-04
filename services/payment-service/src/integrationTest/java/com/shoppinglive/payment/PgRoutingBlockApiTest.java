package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 새 결제 차단 플래그 내부 API(PAY-ROUTE-05). 이 컨텍스트에는 MOCK_2 설정이 없어 TOSS만 후보다. */
class PgRoutingBlockApiTest extends PaymentApiTestSupport {
    static final String BLOCKS = "/v1/internal/pg-routing-blocks";
    static final String WRONG = "wrong-payment-api-test-service-credential";

    ResultActions call(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Service-Token", TOKEN));
    }

    ResultActions block(String pg) throws Exception {
        return call(put(BLOCKS + "/{pgProvider}", pg));
    }

    ResultActions unblock(String pg) throws Exception {
        return call(delete(BLOCKS + "/{pgProvider}", pg));
    }

    static String updatedAt(ResultActions result) throws Exception {
        return JsonPath.read(
                result.andReturn().getResponse().getContentAsString(), "$.data.updatedAt");
    }

    @Test
    @DisplayName("[PAY-ROUTE-05] 바꾼 적 없으면 모든 PG가 우선순위 순서로 blocked=false, updatedAt=null이다")
    void listsAllPgsInPriorityOrder() throws Exception {
        call(get(BLOCKS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].pgProvider").value("TOSS"))
                .andExpect(jsonPath("$.data[0].blocked").value(false))
                .andExpect(jsonPath("$.data[0].updatedAt").value(nullValue()))
                .andExpect(jsonPath("$.data[1].pgProvider").value("MOCK_2"))
                .andExpect(jsonPath("$.data[1].blocked").value(false))
                .andExpect(jsonPath("$.data[1].updatedAt").value(nullValue()));
    }

    @Test
    @DisplayName("[PAY-ROUTE-05] 켜기는 멱등이다: 두 번 켜도 200이고 변경 시각은 처음 켠 시각 그대로다")
    void blockIsIdempotent() throws Exception {
        String first =
                updatedAt(
                        block("TOSS")
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data.pgProvider").value("TOSS"))
                                .andExpect(jsonPath("$.data.blocked").value(true))
                                .andExpect(jsonPath("$.data.updatedAt").value(notNullValue())));

        String second = updatedAt(block("TOSS").andExpect(jsonPath("$.data.blocked").value(true)));

        assertThat(second).isEqualTo(first);
        call(get(BLOCKS))
                .andExpect(jsonPath("$.data[0].blocked").value(true))
                .andExpect(jsonPath("$.data[0].updatedAt").value(first))
                .andExpect(jsonPath("$.data[1].blocked").value(false));
    }

    @Test
    @DisplayName("[PAY-ROUTE-05] 끄기는 멱등이다: 켠 PG를 끄면 시각이 바뀌고, 다시 끄거나 켠 적 없는 PG를 끄면 바꾸지 않는다")
    void unblockIsIdempotent() throws Exception {
        block("TOSS");
        jdbc.update(
                "UPDATE pg_routing_block SET updated_at = updated_at - INTERVAL '1' MINUTE"
                        + " WHERE pg_provider = 'TOSS'");
        String blockedAt =
                updatedAt(call(get(BLOCKS)).andExpect(status().isOk()), "$.data[0].updatedAt");

        String off =
                updatedAt(
                        unblock("TOSS")
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data.pgProvider").value("TOSS"))
                                .andExpect(jsonPath("$.data.blocked").value(false)));
        assertThat(off).isNotNull().isNotEqualTo(blockedAt);
        assertThat(updatedAt(unblock("TOSS").andExpect(jsonPath("$.data.blocked").value(false))))
                .isEqualTo(off);

        unblock("MOCK_2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pgProvider").value("MOCK_2"))
                .andExpect(jsonPath("$.data.blocked").value(false))
                .andExpect(jsonPath("$.data.updatedAt").value(nullValue()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_routing_block", Integer.class))
                .isEqualTo(1);
    }

    static String updatedAt(ResultActions result, String path) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), path);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", WRONG})
    @DisplayName("[PAY-ROUTE-05] 서비스 토큰이 없거나 다르면 조회·켜기·끄기 모두 401이고 플래그는 그대로다")
    void missingOrWrongTokenIsUnauthorized(String token) throws Exception {
        for (MockHttpServletRequestBuilder request :
                List.of(get(BLOCKS), put(BLOCKS + "/TOSS"), delete(BLOCKS + "/TOSS"))) {
            if (!token.isEmpty()) {
                request.header("X-Service-Token", token);
            }
            mvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_routing_block", Integer.class))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNKNOWN_PG", "toss", "MOCK2"})
    @DisplayName("[PAY-ROUTE-05] 모르는 PG 값은 켜기·끄기 모두 400 INVALID_REQUEST이고 행을 만들지 않는다")
    void unknownPgIsBadRequest(String pg) throws Exception {
        block(pg)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        unblock(pg)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_routing_block", Integer.class))
                .isZero();
    }

    @Test
    @DisplayName(
            "[PAY-ROUTE-05][PAY-ROUTE-02] MOCK_2가 없을 때 토스를 막으면 새 결제는 503이고 행이 없으며, 끄면 바로 토스로 201이다")
    void blockingOnlyPgRejectsNewPaymentsUntilUnblocked() throws Exception {
        block("TOSS").andExpect(status().isOk());
        String orderRef = newOrderRef();

        create(orderRef)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("PG_UNAVAILABLE"))
                .andExpect(jsonPath("$.error.message").value("지금 결제를 받을 수 있는 PG가 없습니다."));
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM payment WHERE order_ref = ?",
                                Integer.class,
                                orderRef))
                .isZero();

        unblock("TOSS").andExpect(status().isOk());

        create(orderRef)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.pgProvider").value("TOSS"));
    }

    @Test
    @DisplayName("[PAY-ROUTE-02] 고를 PG가 없어도 같은 orderRef 재요청은 PG를 고르지 않고 기존 결제로 200이다")
    void retryOfExistingPaymentIgnoresRouting() throws Exception {
        String orderRef = newOrderRef();
        String expiresAt = future();
        createJson(body(orderRef, BUYER, 30000, expiresAt)).andExpect(status().isCreated());
        block("TOSS");

        createJson(body(orderRef, BUYER, 30000, expiresAt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pgProvider").value("TOSS"))
                .andExpect(jsonPath("$.data.pgOrderId").value(orderRef + "-1"));
    }

    @Test
    @DisplayName("[PAY-ROUTE-02] 고를 PG가 없으면 다시 고를 수 있는 결제의 결제창은 503이고 결제 행은 updated_at까지 그대로다")
    void reselectableCheckoutWithoutPgIsUnavailable() throws Exception {
        String orderRef = newOrderRef();
        create(orderRef).andExpect(status().isCreated());
        jdbc.update(
                "UPDATE payment SET updated_at = updated_at - INTERVAL '1' MINUTE WHERE order_ref = ?",
                orderRef);
        Map<String, Object> before = row(orderRef);
        block("TOSS");

        checkout(orderRef)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("PG_UNAVAILABLE"));

        assertThat(row(orderRef)).isEqualTo(before);
    }

    @Test
    @DisplayName("[PAY-ROUTE-02][PAY-ROUTE-06] 다시 고를 수 없는 결제의 결제창은 저장된 PG가 막혀 있어도 그 PG로 201이다")
    void notReselectableCheckoutKeepsStoredPg() throws Exception {
        String orderRef = newOrderRef();
        create(orderRef).andExpect(status().isCreated());
        jdbc.update(
                "INSERT INTO pg_call (payment_id, kind, pg_order_id, idempotency_key, outcome,"
                        + " http_status, requested_at)"
                        + " SELECT id, 'CONFIRM', pg_order_id, 'confirm-' || pg_order_id, 'NOT_SENT',"
                        + " 401, now() FROM payment WHERE order_ref = ?",
                orderRef);
        block("TOSS");

        checkout(orderRef)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.pgProvider").value("TOSS"))
                .andExpect(jsonPath("$.data.pgOrderId").value(orderRef + "-2"));
    }

    @Test
    @DisplayName("[PAY-ROUTE-02] 고를 PG가 없어도 만료된 결제의 결제창은 503이 아니라 409 PAYMENT_CLOSED다")
    void expiredCheckoutIsClosedNotUnavailable() throws Exception {
        String orderRef = newOrderRef();
        create(orderRef).andExpect(status().isCreated());
        expire(orderRef);
        block("TOSS");

        checkout(orderRef)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PAYMENT_CLOSED"));
    }

    Map<String, Object> row(String orderRef) {
        return jdbc.queryForMap(
                "SELECT checkout_seq, pg_order_id, pg_provider, status, updated_at FROM payment"
                        + " WHERE order_ref = ?",
                orderRef);
    }
}
