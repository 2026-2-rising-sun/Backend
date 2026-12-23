package com.shoppinglive.commercecore.coupon.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.CommerceCoreServiceApplication;
import com.shoppinglive.commercecore.client.catalog.CatalogClient;
import com.shoppinglive.commercecore.coupon.service.CouponClaimService;
import com.shoppinglive.commercecore.security.MemberSecuritySupport;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.common.security.ServiceTokenAuthenticationFilter;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@Tag("postgres")
@SpringBootTest(
        classes = CommerceCoreServiceApplication.class,
        properties = {
            "CATALOG_COMMERCECORE_SERVICE_TOKEN=" + CouponApiPostgresTest.CATALOG_TOKEN,
            "shoppinglive.outbox.relay.enabled=false",
            "commercecore.sku.inventory-snapshot-delay=1h",
            // Redis가 없는 CI와 같게 쿠폰 수량 게이트를 우회시켜, 이미 받은 쿠폰을 DB로 확인하는 경로를 본다.
            "spring.data.redis.port=1"
        })
@AutoConfigureMockMvc
class CouponApiPostgresTest extends MemberSecuritySupport {
    static final String CATALOG_TOKEN = "test-catalog-token-for-coupon-http-only";
    private static final String SELLER_COUPONS = "/v1/seller/coupons";
    private static final String SNAPSHOTS = "/v1/internal/coupon-snapshots";
    private static final AtomicLong SKU_IDS = new AtomicLong(1000);
    private static final String SCHEMA =
            "coupon_api_" + UUID.randomUUID().toString().replace("-", "");
    private static final String URL = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
    private static final String USER = System.getenv("COMMERCECORE_TEST_POSTGRES_USER");
    private static final String PASSWORD = System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> URL);
        properties.add("spring.datasource.username", () -> USER);
        properties.add("spring.datasource.password", () -> PASSWORD);
        properties.add("spring.datasource.hikari.schema", () -> SCHEMA);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @AfterAll
    static void removeSchema() throws Exception {
        try (Connection connection = DriverManager.getConnection(URL, USER, PASSWORD);
                Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Autowired private MockMvc mvc;
    @Autowired private SkuService skuService;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private CouponClaimService couponClaimService;
    @MockitoBean private CatalogClient catalogClient;

    private final UUID sellerId = UUID.randomUUID();
    private final UUID memberId = UUID.randomUUID();
    private final long whiteSkuId = SKU_IDS.incrementAndGet();
    private final long blackSkuId = SKU_IDS.incrementAndGet();
    private final Instant now = Instant.now();

    @BeforeEach
    void registerProduct() {
        // 같은 상품(8번)의 옵션 두 개
        skuService.registerSku(whiteSkuId, 8, sellerId, 1000, 5);
        skuService.registerSku(blackSkuId, 8, sellerId, 1000, 5);
    }

    private ResultActions send(
            UUID caller, String role, MockHttpServletRequestBuilder request, String body)
            throws Exception {
        return mvc.perform(
                request.header(HttpHeaders.AUTHORIZATION, bearer(caller.toString(), role))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body));
    }

    private ResultActions asSeller(MockHttpServletRequestBuilder request, String body)
            throws Exception {
        return send(sellerId, "SELLER", request, body);
    }

    private ResultActions asMember(MockHttpServletRequestBuilder request) throws Exception {
        return send(memberId, "USER", request, "");
    }

    private ResultActions claim(UUID member, String couponId) throws Exception {
        return send(member, "USER", post("/v1/coupons/{id}/claims", couponId), "");
    }

    // 쿠폰 받기 API는 접수만 하므로, 발급된 쿠폰이 필요한 준비는 발급 처리기가 부르는 서비스를 직접 부른다.
    private String issue(UUID member, String couponId) {
        return couponClaimService.claim(member, couponId).memberCouponId();
    }

    private ResultActions snapshot(String path, Object... variables) throws Exception {
        return mvc.perform(
                get(path, variables)
                        .header(ServiceTokenAuthenticationFilter.HEADER, CATALOG_TOKEN));
    }

    private String couponBody(int limit, Instant startsAt, List<Long> skuIds) throws Exception {
        return objectMapper.writeValueAsString(
                Map.of(
                        "name",
                        "가을 쿠폰",
                        "fixedDiscount",
                        500,
                        "issuanceLimit",
                        limit,
                        "startsAt",
                        startsAt,
                        "endsAt",
                        now.plusSeconds(3600),
                        "expiresAt",
                        now.plusSeconds(7200),
                        "skuIds",
                        skuIds));
    }

    private JsonNode data(ResultActions result) throws Exception {
        return objectMapper
                .readTree(result.andReturn().getResponse().getContentAsByteArray())
                .path("data");
    }

    private String register(int limit, Instant startsAt, List<Long> skuIds) throws Exception {
        return data(asSeller(post(SELLER_COUPONS), couponBody(limit, startsAt, skuIds))
                        .andExpect(status().isCreated()))
                .path("id")
                .asText();
    }

    private String registerOpen(int limit) throws Exception {
        return register(limit, now.minusSeconds(60), List.of(whiteSkuId, blackSkuId));
    }

    private static void expectError(ResultActions result, int status, String code)
            throws Exception {
        result.andExpect(status().is(status)).andExpect(jsonPath("$.error.code").value(code));
    }

    @Test
    @DisplayName("판매자는 쿠폰을 등록해 목록과 상세에서 발급 현황을 확인하고, 수정 요청은 할 수 없다")
    void managesSellerCoupons() throws Exception {
        String couponId = registerOpen(10);
        issue(memberId, couponId);

        asSeller(get(SELLER_COUPONS + "/{id}", couponId), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("가을 쿠폰"))
                .andExpect(jsonPath("$.data.issuanceLimit").value(10))
                .andExpect(jsonPath("$.data.issuedCount").value(1))
                .andExpect(jsonPath("$.data.skuIds", contains((int) whiteSkuId, (int) blackSkuId)));
        asSeller(get(SELLER_COUPONS), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(couponId));
        asSeller(patch(SELLER_COUPONS + "/{id}", couponId), "{}")
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    @DisplayName("없는 쿠폰·다른 판매자의 쿠폰과 SKU·일반 회원의 등록을 구분해 거절한다")
    void rejectsUnauthorizedSellerRequests() throws Exception {
        String couponId = registerOpen(1);
        UUID otherSeller = UUID.randomUUID();
        String body = couponBody(1, now, List.of(whiteSkuId));

        expectError(
                asSeller(get(SELLER_COUPONS + "/{id}", UUID.randomUUID()), ""), 404, "NOT_FOUND");
        expectError(
                send(otherSeller, "SELLER", get(SELLER_COUPONS + "/{id}", couponId), ""),
                403,
                "FORBIDDEN");
        expectError(send(otherSeller, "SELLER", post(SELLER_COUPONS), body), 403, "FORBIDDEN");
        expectError(send(memberId, "USER", post(SELLER_COUPONS), body), 403, "FORBIDDEN");
        expectError(
                asSeller(post(SELLER_COUPONS), couponBody(1, now, List.of(999_999L))),
                404,
                "NOT_FOUND");
    }

    @Test
    @DisplayName("형식이 잘못됐거나 SKU가 중복되거나 종료가 시작보다 빠른 쿠폰은 등록하지 않는다")
    void rejectsInvalidCoupon() throws Exception {
        for (String body :
                List.of(
                        couponBody(0, now, List.of(whiteSkuId)),
                        couponBody(1, now, List.of()),
                        couponBody(1, now, List.of(whiteSkuId, whiteSkuId)),
                        couponBody(1, now.plusSeconds(7200), List.of(whiteSkuId)))) {
            expectError(asSeller(post(SELLER_COUPONS), body), 400, "INVALID_REQUEST");
        }
        asSeller(get(SELLER_COUPONS), "").andExpect(jsonPath("$.data.totalElements").value(0));
    }

    @Test
    @DisplayName("[COUPON-CLAIM-11] 쿠폰을 받으면 받을 수 있는 목록에서 빠지고 내 쿠폰에 나오며, 다시 신청하면 200으로 같은 쿠폰이다")
    void claimsCouponOnce() throws Exception {
        String couponId = registerOpen(2);
        asMember(get("/v1/coupons?size=100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].id", hasItem(couponId)));

        String memberCouponId = issue(memberId, couponId);
        claim(memberId, couponId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(memberCouponId))
                .andExpect(jsonPath("$.data.couponId").value(couponId))
                .andExpect(jsonPath("$.data.status").value("AVAILABLE"));

        asMember(get("/v1/coupons?size=100"))
                .andExpect(jsonPath("$.data[*].id", not(hasItem(couponId))));
        asMember(get("/v1/me/coupons"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(memberCouponId))
                .andExpect(
                        jsonPath("$.data[0].skuIds", contains((int) whiteSkuId, (int) blackSkuId)));
    }

    @Test
    @DisplayName("사용 기한이 지난 쿠폰은 내 쿠폰에서 EXPIRED로 보인다")
    void showsExpiredCoupon() throws Exception {
        String couponId = registerOpen(1);
        issue(memberId, couponId);
        jdbc.update(
                "update coupon_definition set ends_at = starts_at + interval '1 second',"
                        + " expires_at = starts_at + interval '2 seconds' where coupon_id = ?",
                couponId);
        asMember(get("/v1/me/coupons")).andExpect(jsonPath("$.data[0].status").value("EXPIRED"));
    }

    @Test
    @DisplayName("소진됐거나 발급 시작 전인 쿠폰은 목록에 없고, 시작 전 쿠폰은 받을 수 없으며, 없는 쿠폰은 404다")
    void rejectsUnclaimableCoupon() throws Exception {
        String soldOut = registerOpen(1);
        issue(UUID.randomUUID(), soldOut);
        String upcoming = register(1, now.plusSeconds(600), List.of(whiteSkuId));

        asMember(get("/v1/coupons?size=100"))
                .andExpect(jsonPath("$.data[*].id", not(hasItem(soldOut))))
                .andExpect(jsonPath("$.data[*].id", not(hasItem(upcoming))));
        // 소진은 접수 뒤 발급 처리기가 판단한다(CouponClaimKafkaTest).
        expectError(claim(memberId, upcoming), 409, "COUPON_NOT_CLAIMABLE");
        expectError(claim(memberId, UUID.randomUUID().toString()), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("등록·발급·소진 이벤트에 상품 단위 표시 정보를 담고, 재요청에는 이벤트를 남기지 않는다")
    void recordsCouponEvents() throws Exception {
        String couponId = registerOpen(1);
        issue(memberId, couponId);
        issue(memberId, couponId);
        claim(memberId, couponId).andExpect(status().isOk());

        List<JsonNode> events = new ArrayList<>();
        for (String event :
                jdbc.queryForList(
                        "select payload from event_outbox where topic = 'commerce.coupon-info.v1'"
                                + " and message_key = ? order by id",
                        String.class,
                        couponId)) {
            events.add(objectMapper.readTree(event));
        }
        assertThat(events)
                .extracting(event -> event.path("eventType").asText())
                .containsExactly("CouponCreated", "CouponIssued", "CouponSoldOut");
        assertThat(events)
                .extracting(event -> event.path("payload").path("snapshotVersion").asInt())
                .containsExactly(1, 2, 2);
        JsonNode created = events.getFirst().path("payload");
        assertThat(created.path("productIds").toString()).isEqualTo("[8]");
        assertThat(created.path("soldOut").asBoolean()).isFalse();
        JsonNode issued = events.get(1).path("payload");
        assertThat(issued.path("couponId").asText()).isEqualTo(couponId);
        assertThat(issued.path("memberId").asText()).isEqualTo(memberId.toString());
        assertThat(issued.path("soldOut").asBoolean()).isTrue();
        assertThat(issued.has("snapshot")).isFalse();
    }

    @Test
    @DisplayName("Catalog는 발급이 끝나지 않은 쿠폰을 ID 순서로 끝까지 조회하고 한 건도 다시 조회할 수 있다")
    void servesSnapshots() throws Exception {
        List<String> registered = List.of(registerOpen(1), registerOpen(1), registerOpen(1));
        List<String> visited = new ArrayList<>();
        String afterId = "";
        while (afterId != null) {
            JsonNode page =
                    data(
                            snapshot(SNAPSHOTS + "?size=2&afterId={id}", afterId)
                                    .andExpect(status().isOk()));
            page.path("items").forEach(item -> visited.add(item.path("couponId").asText()));
            afterId = page.path("hasNext").asBoolean() ? page.path("nextCursor").asText() : null;
        }
        assertThat(visited).containsAll(registered).isSorted().doesNotHaveDuplicates();

        snapshot(SNAPSHOTS + "/{id}", registered.getFirst())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.snapshotVersion").value(1))
                .andExpect(jsonPath("$.data.productIds", contains(8)));
        expectError(snapshot(SNAPSHOTS + "/{id}", "missing"), 404, "NOT_FOUND");
        asMember(get(SNAPSHOTS)).andExpect(status().isUnauthorized());
    }
}
