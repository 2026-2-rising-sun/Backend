package com.shoppinglive.live.analytics.controller;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.shoppinglive.common.security.test.JwtTestTokens;
import com.shoppinglive.live.security.LiveSecuritySupport;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 손으로 계산한 시청·클릭·주문 데이터를 Flyway 스키마에 넣고 판매자 통계 API 의 값·본인 상품 범위·권한을 HTTP 로 검증한다. CommerceCore 본인 상품
 * 목록만 WireMock 이다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "postgres"})
@Tag("postgres")
@EnabledIfEnvironmentVariable(named = "LIVE_PG_TEST", matches = "1")
@DisplayName("판매자 방송 통계 API (실제 PostgreSQL)")
class SellerAnalyticsPostgresTest extends LiveSecuritySupport {
    private static final long KNIT = 91001;
    private static final long COAT = 91002;
    private static final long OTHERS = 92001;

    static final WireMockServer commerce = new WireMockServer(0);

    static {
        commerce.start();
    }

    @DynamicPropertySource
    static void commerceUrl(DynamicPropertyRegistry properties) {
        properties.add("live.products.commercecore-url", commerce::baseUrl);
    }

    @AfterAll
    static void stop() {
        commerce.stop();
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    private final String seller = sellerBearer();
    private final String otherSeller =
            "Bearer " + TOKENS.token(JwtTestTokens.MEMBER_B, Set.of("SELLER"));
    // 처음에는 소유한 방송도 상품도 없는 판매자다.
    private final String emptySellerId = UUID.randomUUID().toString();
    private final String emptySeller = "Bearer " + TOKENS.token(emptySellerId, Set.of("SELLER"));

    private final String m1 = UUID.randomUUID().toString();
    private final String m2 = UUID.randomUUID().toString();
    private final String m3 = UUID.randomUUID().toString();
    private final UUID v1 = UUID.randomUUID();
    private final UUID v2 = UUID.randomUUID();
    private final UUID v3 = UUID.randomUUID();
    private final UUID guestA = UUID.randomUUID();
    private final UUID guestB = UUID.randomUUID();
    private final UUID secondBrowser = UUID.randomUUID();
    private final UUID liveGuest = UUID.randomUUID();

    private long old;
    private long first;
    private long second;
    private long others;
    private long preparing;
    private long live;

    @BeforeEach
    void seed() {
        jdbc.execute("TRUNCATE TABLE broadcast CASCADE");
        commerce.resetAll();
        // 두 페이지로 나눠 모든 페이지를 읽는지와, Bearer 를 그대로 전달하는지를 함께 확인한다.
        page(seller, 0, 2, product(KNIT, "니트"));
        page(seller, 1, 2, product(COAT, "코트"));
        page(otherSeller, 0, 1, product(OTHERS, "남의 상품"));
        page(emptySeller, 0, 0, "");

        old = broadcast("작년 니트", "ENDED", "2026-09-01T20:00:00+09:00", "2026-09-01T21:00:00+09:00");
        first =
                broadcast(
                        "가을 니트 특가",
                        "ENDED",
                        "2026-11-14T20:00:00+09:00",
                        "2026-11-14T21:00:00+09:00");
        second =
                broadcast(
                        "겨울 코트", "ENDED", "2026-11-21T21:00:00+09:00", "2026-11-21T22:00:00+09:00");
        others =
                broadcastOf(
                        JwtTestTokens.MEMBER_B,
                        "다른 판매자 니트",
                        "ENDED",
                        "2026-11-20T20:00:00+09:00",
                        "2026-11-20T21:00:00+09:00");
        preparing = broadcast("준비 니트", "PREPARING", null, null);
        // UTC 로는 11-22, KST 로는 11-23(월) 0시에 시작한다.
        live = broadcast("지금 니트 라이브", "LIVE", "2026-11-23T00:30:00+09:00", null);

        link(old, KNIT);
        link(first, KNIT, COAT, OTHERS);
        link(second, KNIT);
        link(others, OTHERS);
        link(preparing, KNIT);
        link(live, COAT);

        seedFirst();
        watch(second, v1, m1, 1);
        interaction(second, v1, m1, "BROADCAST_ENTER", null);
        interaction(second, v1, m1, "PRODUCT_IMPRESSION", KNIT);
        // V11 이전에 귀속된 행처럼 결제 묶음 번호가 없는 주문.
        attributed(second, "O-5", m1, KNIT, 7000, 1, null);
        watch(live, liveGuest, null, 3);
        interaction(live, liveGuest, null, "BROADCAST_ENTER", null);
    }

    private void seedFirst() {
        // m1 은 브라우저 두 개(65분 + 1분)를 써서 시청자 1명, 브라우저 2개다.
        watch(first, v1, m1, 65);
        watch(first, secondBrowser, m1, 1);
        watch(first, v2, m2, 4);
        watch(first, v3, m3, 10);
        watch(first, guestA, null, 1);
        watch(first, guestB, null, 2);
        // v1 은 새로고침으로 두 번 입장했다.
        for (UUID viewer : List.of(v1, v1)) interaction(first, viewer, m1, "BROADCAST_ENTER", null);
        interaction(first, secondBrowser, m1, "BROADCAST_ENTER", null);
        interaction(first, v2, m2, "BROADCAST_ENTER", null);
        interaction(first, v3, m3, "BROADCAST_ENTER", null);
        interaction(first, guestA, null, "BROADCAST_ENTER", null);
        interaction(first, guestB, null, "BROADCAST_ENTER", null);

        like(first, m1, true);
        like(first, m2, true);
        like(first, m3, false);
        chat(first, m1);
        chat(first, m1);
        alert(first, m1, "ALERT_SUBSCRIBE", 1);
        alert(first, m2, "ALERT_SUBSCRIBE", 1);
        alert(first, m2, "ALERT_UNSUBSCRIBE", 2);
        alert(first, m3, "ALERT_UNSUBSCRIBE", 1);
        alert(first, m3, "ALERT_SUBSCRIBE", 2);
        for (int i = 0; i < 3; i++) interaction(first, guestA, null, "SHARE", null);

        interaction(first, v1, m1, "PRODUCT_IMPRESSION", KNIT);
        interaction(first, v2, m2, "PRODUCT_IMPRESSION", KNIT);
        interaction(first, v3, m3, "PRODUCT_IMPRESSION", KNIT);
        interaction(first, guestA, null, "PRODUCT_IMPRESSION", KNIT);
        interaction(first, guestB, null, "PRODUCT_IMPRESSION", KNIT);
        interaction(first, v1, m1, "PRODUCT_DETAIL_CLICK", KNIT);
        interaction(first, guestA, null, "PRODUCT_DETAIL_CLICK", KNIT);
        interaction(first, v1, m1, "PRODUCT_BUY_CLICK", KNIT);
        interaction(first, v1, m1, "PRODUCT_IMPRESSION", COAT);
        interaction(first, v2, m2, "PRODUCT_IMPRESSION", COAT);
        interaction(first, v2, m2, "PRODUCT_DETAIL_CLICK", COAT);
        interaction(first, v3, m3, "PRODUCT_IMPRESSION", OTHERS);
        interaction(first, v3, m3, "PRODUCT_DETAIL_CLICK", OTHERS);

        attributed(first, "O-1", m1, KNIT, 10_000, 1, "G-1");
        attributed(first, "O-2", m2, COAT, 30_000, 3, "G-2");
        attributed(first, "O-3", m3, OTHERS, 99_999, 9, "G-3");
        onAir(first, "O-1", m1, KNIT, 10_000, 1);
        onAir(first, "O-2", m2, COAT, 30_000, 3);
        onAir(first, "O-3", m3, OTHERS, 99_999, 9);
        // 시청하지 않은 회원의 방송 시간 내 주문은 상품 총 거래에만 잡힌다.
        onAir(first, "O-4", UUID.randomUUID().toString(), KNIT, 5_000, 2);

        long promotion =
                jdbc.queryForObject(
                        """
                        INSERT INTO broadcast_promotion (broadcast_id, request_key, fingerprint, type, title,
                            attributes, status, version, created_at, updated_at)
                        VALUES (?, ?, 'fp', 'COUPON_DROP', '쿠폰', '{}', 'OPEN', 0, now(), now()) RETURNING id
                        """,
                        Long.class,
                        first,
                        UUID.randomUUID().toString());
        jdbc.update(
                "INSERT INTO broadcast_promotion_coupon_use VALUES (?, ?, 'G-1', now())",
                promotion,
                m1);
    }

    @Test
    @DisplayName("목록은 시작한 본인 방송을 최신순으로 보여 주고 직전 대비는 검색어와 무관한 최근 종료 방송 두 건이다")
    void listsOwnStartedBroadcastsAndComparesLatestEnded() throws Exception {
        JsonNode data = data(seller, "/v1/seller/analytics/broadcasts");

        assertThat(ids(data.at("/items"))).containsExactly(live, second, first, old);
        assertThat(data.get("totalElements").asLong()).isEqualTo(4);
        assertThat(data.get("totalPages").asInt()).isEqualTo(1);
        assertThat(data.get("size").asInt()).isEqualTo(10);
        JsonNode liveItem = data.at("/items/0");
        assertThat(liveItem.get("status").asText()).isEqualTo("LIVE");
        assertThat(liveItem.get("startedAt").asText()).isEqualTo("2026-11-22T15:30:00Z");
        assertThat(liveItem.get("endedAt").isNull()).isTrue();
        assertThat(liveItem.get("thumbnailId").isNull()).isTrue();
        assertThat(liveItem.get("enterCount").asLong()).isEqualTo(1);
        assertThat(data.at("/items/2/enterCount").asLong()).isEqualTo(7);
        assertThat(data.at("/latest/broadcastId").asLong()).isEqualTo(second);
        assertThat(data.at("/latest/metrics/attributedAmount").asLong()).isEqualTo(7000);
        assertThat(data.at("/latest/metrics/productAmount").asLong()).isZero();
        assertThat(data.at("/previous/broadcastId").asLong()).isEqualTo(first);
        assertThat(data.at("/previous/metrics/attributedAmount").asLong()).isEqualTo(40_000);

        JsonNode searched = data(seller, "/v1/seller/analytics/broadcasts?query=니트&page=1&size=2");
        assertThat(ids(searched.at("/items"))).containsExactly(old);
        assertThat(searched.get("totalElements").asLong()).isEqualTo(3);
        assertThat(searched.get("totalPages").asInt()).isEqualTo(2);
        assertThat(searched.at("/latest/broadcastId").asLong()).isEqualTo(second);
        // LIKE 와일드카드는 문자 그대로 찾는다.
        assertThat(data(seller, "/v1/seller/analytics/broadcasts?query=%25").get("items"))
                .isEmpty();
        assertThat(data(seller, "/v1/seller/analytics/broadcasts?query=_").get("items")).isEmpty();

        commerce.verify(
                WireMock.getRequestedFor(urlPathEqualTo("/v1/seller/products"))
                        .withQueryParam("page", equalTo("1"))
                        .withQueryParam("size", equalTo("100"))
                        .withHeader("Authorization", equalTo(seller)));
    }

    @Test
    @DisplayName("상세는 방송 전체 시청 지표와 본인 상품 매출·상품별 실적·유지 곡선을 정의대로 계산한다")
    void calculatesDetailMetrics() throws Exception {
        JsonNode data = data(seller, "/v1/seller/analytics/broadcasts/" + first);

        assertThat(data.at("/broadcast/status").asText()).isEqualTo("ENDED");
        assertThat(data.at("/broadcast/endedAt").asText()).isEqualTo("2026-11-14T12:00:00Z");
        // 83분 * 60 / max(입장 7, 브라우저 6) = 711.4초.
        assertThat(data.get("metrics"))
                .isEqualTo(
                        json(
                                """
                                {"enterCount":7,"viewerCount":5,"likeCount":2,"chatCount":2,
                                 "avgWatchSeconds":711,"alertCount":2,"shareCount":3,
                                 "attributedAmount":40000,"attributedOrders":2,"attributedQuantity":4,
                                 "productAmount":45000,"productOrders":3,"productQuantity":6}
                                """));
        assertThat(data.get("products"))
                .isEqualTo(
                        json(
                                """
                                [{"productId":91001,"name":"니트","attributedAmount":10000,"attributedOrders":1,
                                  "attributedQuantity":1,"productAmount":15000,"productOrders":2,"productQuantity":3,
                                  "impressions":5,"detailClicks":2,"buyClicks":1},
                                 {"productId":91002,"name":"코트","attributedAmount":30000,"attributedOrders":1,
                                  "attributedQuantity":3,"productAmount":30000,"productOrders":1,"productQuantity":3,
                                  "impressions":2,"detailClicks":1,"buyClicks":0}]
                                """));
        JsonNode retention = data.get("retention");
        assertThat(retention).hasSize(61);
        // 브라우저별 시청 분: 65, 1, 4, 10, 1, 2.
        int[][] expected = {{0, 6}, {1, 4}, {2, 3}, {4, 2}, {10, 1}, {60, 1}};
        for (int[] point : expected) {
            assertThat(retention.get(point[0]).get("minute").asInt()).isEqualTo(point[0]);
            assertThat(retention.get(point[0]).get("viewers").asLong()).isEqualTo(point[1]);
        }
    }

    @Test
    @DisplayName("기본 분석은 최신 방송 시작일까지 30일의 깔때기·방송 묶음·관계 표를 계산한다")
    void calculatesDefaultInsights() throws Exception {
        JsonNode data = data(seller, "/v1/seller/analytics/insights");

        assertThat(data.get("from").asText()).isEqualTo("2026-10-25");
        assertThat(data.get("to").asText()).isEqualTo("2026-11-23");
        assertThat(ids(data.at("/filters/broadcasts"))).containsExactly(live, second, first);
        assertThat(data.at("/filters/products"))
                .isEqualTo(
                        json(
                                """
                                [{"productId":91001,"name":"니트"},{"productId":91002,"name":"코트"}]
                                """));
        assertThat(funnel(data)).containsExactly(6L, 5L, 3L, 1L, 2L);
        assertThat(data.at("/funnel/0/stage").asText()).isEqualTo("ENTER");
        assertThat(data.at("/funnel/4/stage").asText()).isEqualTo("PURCHASE");
        assertThat(groups(data))
                .containsExactly(
                        live + "|지금 니트 라이브|1|0|0|0|0|0",
                        second + "|겨울 코트|1|1|0|1|1|7000",
                        first + "|가을 니트 특가|5|7|4|2|2|40000");
        assertThat(data.at("/relations/watchTime"))
                .isEqualTo(
                        json(
                                """
                                [{"bucket":"1분 이하","viewers":2,"buyers":1,"conversionPct":50.0},
                                 {"bucket":"2~5분","viewers":3,"buyers":1,"conversionPct":33.3},
                                 {"bucket":"6~15분","viewers":1,"buyers":0,"conversionPct":0.0},
                                 {"bucket":"16분 이상","viewers":1,"buyers":1,"conversionPct":100.0}]
                                """));
        assertThat(data.at("/relations/engagement"))
                .isEqualTo(
                        json(
                                """
                                [{"segment":"CHAT","viewers":1,"buyers":1,"conversionPct":100.0},
                                 {"segment":"LIKE_ONLY","viewers":1,"buyers":1,"conversionPct":100.0},
                                 {"segment":"NONE","viewers":5,"buyers":1,"conversionPct":20.0}]
                                """));
        assertThat(data.at("/relations/coupon"))
                .isEqualTo(
                        json(
                                """
                                [{"used":true,"orders":1,"amount":10000,"avgAmount":10000},
                                 {"used":false,"orders":2,"amount":37000,"avgAmount":18500}]
                                """));
    }

    @Test
    @DisplayName("묶음 기준은 KST 요일·시간과 상품으로 바꿀 수 있고 같은 시청자는 묶음 안에서 한 번만 센다")
    void groupsByWeekdayHourAndProduct() throws Exception {
        assertThat(groups(data(seller, "/v1/seller/analytics/insights?groupBy=WEEKDAY")))
                .containsExactly("1|월|1|0|0|0|0|0", "6|토|5|8|4|2|3|47000");
        assertThat(groups(data(seller, "/v1/seller/analytics/insights?groupBy=HOUR")))
                .containsExactly(
                        "0|0시|1|0|0|0|0|0", "20|20시|5|7|4|2|2|40000", "21|21시|1|1|0|1|1|7000");
        assertThat(groups(data(seller, "/v1/seller/analytics/insights?groupBy=PRODUCT")))
                .containsExactly("91002|코트|2|2|1|1|1|30000", "91001|니트|5|6|3|1|2|17000");
    }

    @Test
    @DisplayName("기간·방송·상품·시청자 구분 필터는 모든 표에 같이 적용되고 비회원은 구매가 없다")
    void appliesFilters() throws Exception {
        JsonNode members = data(seller, "/v1/seller/analytics/insights?viewer=MEMBER");
        assertThat(funnel(members)).containsExactly(3L, 3L, 2L, 1L, 2L);
        assertThat(members.at("/relations/watchTime/0/viewers").asLong()).isEqualTo(1);

        JsonNode guests = data(seller, "/v1/seller/analytics/insights?viewer=GUEST");
        assertThat(funnel(guests)).containsExactly(3L, 2L, 1L, 0L, 0L);
        assertThat(guests.at("/groups/2/amount").asLong()).isZero();
        assertThat(guests.at("/relations/engagement/2/viewers").asLong()).isEqualTo(3);
        assertThat(guests.at("/relations/engagement/2/buyers").asLong()).isZero();
        assertThat(guests.at("/relations/coupon/0/orders").asLong()).isZero();
        assertThat(guests.at("/relations/coupon/1/orders").asLong()).isZero();

        // 코트를 연결한 방송(가을·라이브)만 남고 상품 단계와 매출은 코트만 센다.
        JsonNode coat = data(seller, "/v1/seller/analytics/insights?productId=" + COAT);
        assertThat(funnel(coat)).containsExactly(6L, 2L, 1L, 0L, 1L);
        assertThat(groups(coat))
                .containsExactly(
                        live + "|지금 니트 라이브|1|0|0|0|0|0", first + "|가을 니트 특가|5|2|1|1|1|30000");
        // 선택 목록은 필터에 따라 줄지 않는다.
        assertThat(ids(coat.at("/filters/broadcasts"))).containsExactly(live, second, first);

        JsonNode one = data(seller, "/v1/seller/analytics/insights?broadcastId=" + second);
        assertThat(funnel(one)).containsExactly(1L, 1L, 0L, 0L, 1L);

        // KST 날짜 기준이라 11-23 0시 30분 방송은 11-22 까지의 조회에 들지 않는다.
        JsonNode range =
                data(seller, "/v1/seller/analytics/insights?from=2026-11-14&to=2026-11-22");
        assertThat(ids(range.at("/filters/broadcasts"))).containsExactly(second, first);
        JsonNode fromOld = data(seller, "/v1/seller/analytics/insights?from=2026-09-01");
        assertThat(ids(fromOld.at("/filters/broadcasts")))
                .containsExactly(live, second, first, old);

        // 본인 방송이지만 기간 밖이면 404 가 아니라 빈 결과다.
        JsonNode outside = data(seller, "/v1/seller/analytics/insights?broadcastId=" + old);
        assertThat(funnel(outside)).containsExactly(0L, 0L, 0L, 0L, 0L);
        assertThat(outside.get("groups")).isEmpty();
        assertThat(outside.at("/relations/watchTime")).hasSize(4);
        assertThat(outside.at("/relations/engagement")).hasSize(3);
        assertThat(outside.at("/relations/coupon")).hasSize(2);
    }

    @Test
    @DisplayName("방송은 소유자에게만, 매출은 그중 본인 상품만 보이고 남의 상품을 연결해도 남의 방송 통계는 404 다")
    void scopesToOwnerAndOwnProducts() throws Exception {
        // 다른 판매자 방송에 내 상품을 연결하고 주문이 생겨도 내 통계에는 나오지 않는다.
        link(others, KNIT);
        attributed(others, "O-7", m1, KNIT, 4_000, 1, "G-7");
        attributed(others, "O-8", m2, OTHERS, 2_000, 1, "G-8");
        onAir(others, "O-7", m1, KNIT, 4_000, 1);
        onAir(others, "O-8", m2, OTHERS, 2_000, 1);

        assertThat(ids(data(seller, "/v1/seller/analytics/broadcasts").get("items")))
                .containsExactly(live, second, first, old);
        assertThat(ids(data(seller, "/v1/seller/analytics/insights").at("/filters/broadcasts")))
                .containsExactly(live, second, first);

        // 방송 주인은 자기 상품의 매출만 본다. 연결된 남의 상품 매출은 빠진다.
        assertThat(ids(data(otherSeller, "/v1/seller/analytics/broadcasts").get("items")))
                .containsExactly(others);
        JsonNode theirs = data(otherSeller, "/v1/seller/analytics/broadcasts/" + others);
        assertThat(theirs.at("/metrics/attributedAmount").asLong()).isEqualTo(2_000);
        assertThat(theirs.at("/metrics/productAmount").asLong()).isEqualTo(2_000);
        assertThat(values(theirs.get("products"), row -> row.get("productId").asLong()))
                .containsExactly(OTHERS);
        assertThat(funnel(data(otherSeller, "/v1/seller/analytics/insights")))
                .containsExactly(0L, 0L, 0L, 0L, 1L);

        // first 에는 다른 판매자의 상품이 연결돼 있지만 그의 방송이 아니다.
        for (String path :
                List.of(
                        "/v1/seller/analytics/broadcasts/" + first,
                        "/v1/seller/analytics/broadcasts/" + second,
                        "/v1/seller/analytics/broadcasts/" + preparing,
                        "/v1/seller/analytics/insights?broadcastId=" + first,
                        "/v1/seller/analytics/insights?broadcastId=" + second,
                        "/v1/seller/analytics/insights?productId=" + KNIT)) {
            mvc.perform(get(path).header("Authorization", otherSeller))
                    .andExpect(status().isNotFound());
        }
        for (String path :
                List.of(
                        "/v1/seller/analytics/broadcasts/" + others,
                        "/v1/seller/analytics/broadcasts/" + preparing,
                        "/v1/seller/analytics/broadcasts/999999999",
                        "/v1/seller/analytics/insights?broadcastId=" + others,
                        "/v1/seller/analytics/insights?productId=" + OTHERS)) {
            mvc.perform(get(path).header("Authorization", seller)).andExpect(status().isNotFound());
        }

        JsonNode nothing = data(emptySeller, "/v1/seller/analytics/broadcasts");
        assertThat(nothing.get("items")).isEmpty();
        assertThat(nothing.get("latest").isNull()).isTrue();
        assertThat(nothing.get("previous").isNull()).isTrue();
        JsonNode emptyInsights = data(emptySeller, "/v1/seller/analytics/insights");
        assertThat(funnel(emptyInsights)).containsExactly(0L, 0L, 0L, 0L, 0L);
        assertThat(emptyInsights.at("/filters/broadcasts")).isEmpty();
        mvc.perform(
                        get("/v1/seller/analytics/broadcasts/" + first)
                                .header("Authorization", emptySeller))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("상품이 하나도 없는 판매자도 본인 방송의 시청 지표를 보고 매출은 0 이다")
    void showsOwnBroadcastsWithoutAnyOwnProduct() throws Exception {
        long bare =
                broadcastOf(
                        emptySellerId,
                        "상품 없는 방송",
                        "ENDED",
                        "2026-11-19T20:00:00+09:00",
                        "2026-11-19T21:00:00+09:00");
        // 남의 상품만 연결하고 그 주문이 있어도 내 매출이 아니다.
        link(bare, KNIT);
        attributed(bare, "O-9", m1, KNIT, 8_000, 1, "G-9");
        onAir(bare, "O-9", m1, KNIT, 8_000, 1);
        watch(bare, guestA, null, 3);
        interaction(bare, guestA, null, "BROADCAST_ENTER", null);

        JsonNode list = data(emptySeller, "/v1/seller/analytics/broadcasts");
        assertThat(ids(list.get("items"))).containsExactly(bare);
        assertThat(list.at("/latest/metrics/viewerCount").asLong()).isEqualTo(1);
        assertThat(list.at("/latest/metrics/attributedAmount").asLong()).isZero();
        assertThat(list.at("/latest/metrics/productAmount").asLong()).isZero();
        JsonNode detail = data(emptySeller, "/v1/seller/analytics/broadcasts/" + bare);
        assertThat(detail.at("/metrics/enterCount").asLong()).isEqualTo(1);
        assertThat(detail.at("/metrics/attributedOrders").asLong()).isZero();
        assertThat(detail.get("products")).isEmpty();
        assertThat(detail.at("/retention/0/viewers").asLong()).isEqualTo(1);

        for (String groupBy : List.of("BROADCAST", "WEEKDAY", "HOUR")) {
            JsonNode insights =
                    data(emptySeller, "/v1/seller/analytics/insights?groupBy=" + groupBy);
            assertThat(insights.get("to").asText()).isEqualTo("2026-11-19");
            assertThat(funnel(insights)).containsExactly(1L, 0L, 0L, 0L, 0L);
            assertThat(insights.at("/groups/0/viewers").asLong()).isEqualTo(1);
            assertThat(insights.at("/groups/0/amount").asLong()).isZero();
            assertThat(insights.at("/filters/products")).isEmpty();
            assertThat(insights.at("/relations/watchTime/1/viewers").asLong()).isEqualTo(1);
            assertThat(insights.at("/relations/watchTime/1/buyers").asLong()).isZero();
            assertThat(insights.at("/relations/coupon/1/orders").asLong()).isZero();
        }
        assertThat(data(emptySeller, "/v1/seller/analytics/insights?groupBy=PRODUCT").get("groups"))
                .isEmpty();
        assertThat(funnel(data(emptySeller, "/v1/seller/analytics/insights?broadcastId=" + bare)))
                .containsExactly(1L, 0L, 0L, 0L, 0L);
    }

    @Test
    @DisplayName("소유자 없는 기존 방송은 상품이 연결돼 있어도 어느 판매자의 통계에도 나오지 않는다")
    void excludesOwnerlessBroadcasts() throws Exception {
        long shared =
                broadcastOf(
                        null,
                        "소유자 없는 니트",
                        "ENDED",
                        "2026-11-25T20:00:00+09:00",
                        "2026-11-25T21:00:00+09:00");
        link(shared, KNIT, OTHERS);
        attributed(shared, "O-10", m1, KNIT, 6_000, 1, "G-10");
        onAir(shared, "O-10", m1, KNIT, 6_000, 1);

        assertThat(ids(data(seller, "/v1/seller/analytics/broadcasts").get("items")))
                .containsExactly(live, second, first, old);
        assertThat(
                        data(seller, "/v1/seller/analytics/broadcasts")
                                .at("/latest/broadcastId")
                                .asLong())
                .isEqualTo(second);
        JsonNode insights = data(seller, "/v1/seller/analytics/insights");
        assertThat(insights.get("to").asText()).isEqualTo("2026-11-23");
        assertThat(funnel(insights)).containsExactly(6L, 5L, 3L, 1L, 2L);
        for (String bearer : List.of(seller, otherSeller)) {
            mvc.perform(
                            get("/v1/seller/analytics/broadcasts/" + shared)
                                    .header("Authorization", bearer))
                    .andExpect(status().isNotFound());
            mvc.perform(
                            get("/v1/seller/analytics/insights?broadcastId=" + shared)
                                    .header("Authorization", bearer))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    @DisplayName("비로그인 401, 일반 회원 403, 잘못된 입력 400, 상품 조회 실패 503 이다")
    void rejectsUnauthorizedInvalidAndUnavailable() throws Exception {
        for (String path :
                List.of(
                        "/v1/seller/analytics/broadcasts",
                        "/v1/seller/analytics/broadcasts/" + first,
                        "/v1/seller/analytics/insights")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).header("Authorization", userBearer()))
                    .andExpect(status().isForbidden());
        }
        assertThat(commerce.getAllServeEvents()).isEmpty();

        for (String path :
                List.of(
                        "/v1/seller/analytics/broadcasts?size=0",
                        "/v1/seller/analytics/broadcasts?size=101",
                        "/v1/seller/analytics/broadcasts?page=-1",
                        "/v1/seller/analytics/insights?from=2026-11-02&to=2026-11-01",
                        "/v1/seller/analytics/insights?from=11-01",
                        "/v1/seller/analytics/insights?viewer=ROBOT",
                        "/v1/seller/analytics/insights?groupBy=MONTH")) {
            mvc.perform(get(path).header("Authorization", seller))
                    .andExpect(status().isBadRequest());
        }

        // 두 번째 페이지 실패도 부분 결과 없이 503 이다.
        commerce.stubFor(
                stub(seller, 1).willReturn(WireMock.aResponse().withStatus(500).withBody("x")));
        mvc.perform(get("/v1/seller/analytics/broadcasts").header("Authorization", seller))
                .andExpect(status().isServiceUnavailable());
        commerce.stubFor(stub(seller, 1).willReturn(okJson("{\"success\":true,\"data\":{}}")));
        mvc.perform(get("/v1/seller/analytics/insights").header("Authorization", seller))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    @DisplayName("연결을 해제해도 주문이 남은 본인 상품은 상세·상품 묶음·상품 필터에 남는다")
    void keepsSalesOfUnlinkedProducts() throws Exception {
        JsonNode before = data(seller, "/v1/seller/analytics/broadcasts/" + first);
        // 가을 방송은 코트(주문 있음)를, 겨울 방송은 유일한 본인 상품 니트(귀속 주문만 있음)를 해제한다.
        unlink(first, COAT);
        unlink(second, KNIT);
        unlink(live, COAT);
        // 방송 시간 내 주문만 남은 방송.
        long windowOnly =
                broadcast(
                        "해제한 방송",
                        "ENDED",
                        "2026-11-18T20:00:00+09:00",
                        "2026-11-18T21:00:00+09:00");
        onAir(windowOnly, "O-6", m2, COAT, 3_000, 1);

        JsonNode detail = data(seller, "/v1/seller/analytics/broadcasts/" + first);
        assertThat(detail.get("metrics")).isEqualTo(before.get("metrics"));
        assertThat(detail.get("products")).isEqualTo(before.get("products"));
        assertThat(ids(data(seller, "/v1/seller/analytics/broadcasts").get("items")))
                .containsExactly(live, second, windowOnly, first, old);
        assertThat(
                        data(seller, "/v1/seller/analytics/broadcasts/" + second)
                                .at("/products/0/attributedAmount")
                                .asLong())
                .isEqualTo(7000);
        // 연결도 주문도 없게 된 상품은 남지 않지만 방송은 소유자의 것이라 그대로 보인다.
        assertThat(data(seller, "/v1/seller/analytics/broadcasts/" + live).get("products"))
                .isEmpty();

        JsonNode insights = data(seller, "/v1/seller/analytics/insights?groupBy=PRODUCT");
        assertThat(insights.get("to").asText()).isEqualTo("2026-11-23");
        assertThat(groups(insights))
                .containsExactly("91002|코트|2|2|1|1|1|30000", "91001|니트|5|6|3|1|2|17000");
        assertThat(values(insights.at("/filters/products"), row -> row.get("productId").asLong()))
                .containsExactly(KNIT, COAT);
        assertThat(
                        values(
                                data(seller, "/v1/seller/analytics/insights?productId=" + COAT)
                                        .get("groups"),
                                row -> row.get("key").asLong()))
                .containsExactly(windowOnly, first);
        mvc.perform(
                        get("/v1/seller/analytics/insights?broadcastId=" + second)
                                .header("Authorization", seller))
                .andExpect(status().isOk());

        // 다른 판매자에게는 여전히 없는 방송이다.
        mvc.perform(
                        get("/v1/seller/analytics/broadcasts/" + second)
                                .header("Authorization", otherSeller))
                .andExpect(status().isNotFound());
        mvc.perform(
                        get("/v1/seller/analytics/broadcasts/" + windowOnly)
                                .header("Authorization", otherSeller))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("기본 기간은 다른 판매자의 더 늦은 방송이 아니라 본인 방송의 최신 시작일까지다")
    void defaultsToOwnLatestBroadcast() throws Exception {
        long later =
                broadcastOf(
                        JwtTestTokens.MEMBER_B,
                        "남의 연말 방송",
                        "ENDED",
                        "2027-03-01T20:00:00+09:00",
                        "2027-03-01T21:00:00+09:00");
        link(later, OTHERS);

        JsonNode mine = data(seller, "/v1/seller/analytics/insights");
        assertThat(mine.get("from").asText()).isEqualTo("2026-10-25");
        assertThat(mine.get("to").asText()).isEqualTo("2026-11-23");
        JsonNode theirs = data(otherSeller, "/v1/seller/analytics/insights");
        assertThat(theirs.get("to").asText()).isEqualTo("2027-03-01");
    }

    @Test
    @DisplayName("지원 범위를 벗어난 날짜와 2년을 넘는 기간은 500 이 아니라 400 이다")
    void rejectsAbsurdDateRanges() throws Exception {
        for (String range :
                List.of(
                        "from=1999-12-31",
                        "to=2101-01-01",
                        "from=%2B999999999-12-31",
                        "to=-999999999-01-01",
                        "to=%2B999999999-12-31",
                        "from=2020-01-01&to=2022-01-02",
                        // from 만 줘도 본인 최신 방송일까지 2년을 넘으면 거절한다.
                        "from=2024-11-01")) {
            mvc.perform(
                            get(java.net.URI.create("/v1/seller/analytics/insights?" + range))
                                    .header("Authorization", seller))
                    .andExpect(status().isBadRequest());
        }
        for (String range :
                List.of("from=2024-11-23", "from=2020-01-01&to=2022-01-01", "to=2000-01-01")) {
            mvc.perform(
                            get("/v1/seller/analytics/insights?" + range)
                                    .header("Authorization", seller))
                    .andExpect(status().isOk());
        }
    }

    private void unlink(long broadcastId, long productId) {
        jdbc.update(
                "DELETE FROM broadcast_product WHERE broadcast_id = ? AND product_id = ?",
                broadcastId,
                productId);
    }

    private static com.github.tomakehurst.wiremock.client.MappingBuilder stub(
            String bearer, int page) {
        return WireMock.get(urlPathEqualTo("/v1/seller/products"))
                .withQueryParam("page", equalTo(String.valueOf(page)))
                .withHeader("Authorization", equalTo(bearer));
    }

    private static void page(String bearer, int page, int totalPages, String items) {
        commerce.stubFor(
                stub(bearer, page)
                        .willReturn(
                                okJson(
                                        "{\"success\":true,\"data\":{\"items\":["
                                                + items
                                                + "],\"page\":"
                                                + page
                                                + ",\"totalPages\":"
                                                + totalPages
                                                + "},\"error\":null}")));
    }

    private static String product(long id, String name) {
        return "{\"productId\":" + id + ",\"name\":\"" + name + "\"}";
    }

    private JsonNode data(String bearer, String path) throws Exception {
        String body =
                mvc.perform(get(java.net.URI.create(encode(path))).header("Authorization", bearer))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return mapper.readTree(body).get("data");
    }

    // 한글 검색어만 인코딩한다. 이미 인코딩한 %25 는 그대로 둔다.
    private static String encode(String path) {
        return path.replace(
                "니트", java.net.URLEncoder.encode("니트", java.nio.charset.StandardCharsets.UTF_8));
    }

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private static List<Long> ids(JsonNode rows) {
        return values(rows, row -> row.get("broadcastId").asLong());
    }

    private static List<Long> funnel(JsonNode data) {
        return values(data.get("funnel"), row -> row.get("viewers").asLong());
    }

    // key|label|viewers|impressions|clicks|buyers|orders|amount
    private static List<String> groups(JsonNode data) {
        return values(
                data.get("groups"),
                row ->
                        String.join(
                                "|",
                                row.get("key").asText(),
                                row.get("label").asText(),
                                row.get("viewers").asText(),
                                row.get("impressions").asText(),
                                row.get("clicks").asText(),
                                row.get("buyers").asText(),
                                row.get("orders").asText(),
                                row.get("amount").asText()));
    }

    private static <T> List<T> values(JsonNode rows, Function<JsonNode, T> value) {
        List<T> values = new ArrayList<>();
        rows.forEach(row -> values.add(value.apply(row)));
        return values;
    }

    private static OffsetDateTime time(String value) {
        return value == null ? null : OffsetDateTime.parse(value);
    }

    private long broadcast(String title, String status, String startedAt, String endedAt) {
        return broadcastOf(JwtTestTokens.SELLER, title, status, startedAt, endedAt);
    }

    private long broadcastOf(
            String sellerId, String title, String status, String startedAt, String endedAt) {
        String key = UUID.randomUUID().toString();
        return jdbc.queryForObject(
                """
                INSERT INTO broadcast (created_at, updated_at, request_key, fingerprint, title, scheduled_at,
                    channel_arn, playback_url, status, started_at, ended_at, seller_id)
                VALUES (now(), now(), ?, 'fp', ?, now(), ?, 'https://example.live-video.net/x', ?, ?, ?, ?)
                RETURNING id
                """,
                Long.class,
                key,
                title,
                "arn:aws:ivs:channel/" + key,
                status,
                time(startedAt),
                time(endedAt),
                sellerId);
    }

    private void link(long broadcastId, long... productIds) {
        for (int position = 0; position < productIds.length; position++) {
            jdbc.update(
                    "INSERT INTO broadcast_product (created_at, updated_at, broadcast_id, product_id,"
                            + " sales_id, position) VALUES (now(), now(), ?, ?, ?, ?)",
                    broadcastId,
                    productIds[position],
                    productIds[position],
                    position);
        }
    }

    private void watch(long broadcastId, UUID viewer, String member, int minutes) {
        jdbc.update(
                "INSERT INTO viewer_watch_minute (broadcast_id, viewer_id, minute_offset, member_id,"
                        + " recorded_at) SELECT ?, ?, minute, ?, now() FROM generate_series(0, ?) minute",
                broadcastId,
                viewer,
                member,
                minutes - 1);
    }

    private void interaction(
            long broadcastId, UUID viewer, String member, String type, Long productId) {
        jdbc.update(
                "INSERT INTO broadcast_interaction (broadcast_id, viewer_id, member_id, type,"
                        + " product_id, occurred_at) VALUES (?, ?, ?, ?, ?, now())",
                broadcastId,
                viewer,
                member,
                type,
                productId);
    }

    private void alert(long broadcastId, String member, String type, int order) {
        jdbc.update(
                "INSERT INTO broadcast_interaction (broadcast_id, viewer_id, member_id, type,"
                        + " occurred_at) VALUES (?, ?, ?, ?, now() + make_interval(secs => ?))",
                broadcastId,
                UUID.randomUUID(),
                member,
                type,
                order);
    }

    private void like(long broadcastId, String member, boolean liked) {
        jdbc.update(
                "INSERT INTO broadcast_member_like VALUES (?, ?, ?, 1)",
                broadcastId,
                member,
                liked);
    }

    private void chat(long broadcastId, String member) {
        jdbc.update(
                "INSERT INTO broadcast_chat (broadcast_id, member_id, display_name, content,"
                        + " created_at) VALUES (?, ?, '시청자', '안녕하세요', now())",
                broadcastId,
                UUID.fromString(member));
    }

    private void attributed(
            long broadcastId,
            String order,
            String member,
            long productId,
            long amount,
            int quantity,
            String group) {
        jdbc.update(
                "INSERT INTO broadcast_attributed_order (order_number, broadcast_id, member_id,"
                        + " product_id, amount, quantity, payment_group_number, clicked_at, paid_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, now(), now())",
                order,
                broadcastId,
                member,
                productId,
                amount,
                quantity,
                group);
    }

    private void onAir(
            long broadcastId,
            String order,
            String member,
            long productId,
            long amount,
            int quantity) {
        jdbc.update(
                "INSERT INTO broadcast_window_order (broadcast_id, order_number,"
                        + " payment_group_number, member_id, product_id, amount, quantity, paid_at)"
                        + " VALUES (?, ?, 'G', ?, ?, ?, ?, now())",
                broadcastId,
                order,
                member,
                productId,
                amount,
                quantity);
    }
}
