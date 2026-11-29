package com.shoppinglive.live.broadcast.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.security.test.JwtTestTokens;
import com.shoppinglive.live.broadcast.dto.BroadcastInput;
import com.shoppinglive.live.broadcast.service.BroadcastService;
import com.shoppinglive.live.client.ivs.IvsConfiguration;
import com.shoppinglive.live.security.LiveSecuritySupport;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:broadcast_ownership;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            // 소유자의 방송 시작이 성공해야 404 가 소유자 검사 때문임을 비교할 수 있다.
            "live.ivs.stub-ready=true"
        })
@AutoConfigureMockMvc
@DisplayName("방송 소유자: 판매자 관리 API 접근 범위와 등록 멱등")
class BroadcastOwnershipHttpTest extends LiveSecuritySupport {
    private static final long MISSING = 999_999_999L;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired BroadcastService broadcasts;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    private final String owner = sellerBearer();
    private final String stranger =
            "Bearer " + TOKENS.token(JwtTestTokens.MEMBER_B, Set.of("SELLER"));

    /** 방송·연결·프로모션의 현재 값으로 만든 요청. 모두 소유자에게는 유효한 입력이다. */
    private record Target(long broadcastId, long version, long linkId, long promotionId) {}

    @BeforeEach
    void clear() {
        jdbc.execute("SET REFERENTIAL_INTEGRITY FALSE");
        for (String table :
                List.of("broadcast_promotion", "broadcast_product", "broadcast", "event_outbox"))
            jdbc.update("DELETE FROM " + table);
        jdbc.execute("SET REFERENTIAL_INTEGRITY TRUE");
    }

    // 키는 Spring MVC 에 선언된 매핑이다. 아래 완전성 테스트가 새 판매자 방송 API 의 누락을 잡는다.
    private static Map<String, Function<Target, MockHttpServletRequestBuilder>> endpoints() {
        String base = "/v1/seller/broadcasts/{id}";
        String promotions = "/v1/seller/broadcasts/{broadcastId}/promotions";
        Map<String, Function<Target, MockHttpServletRequestBuilder>> endpoints =
                new LinkedHashMap<>();
        endpoints.put("GET " + base, t -> get(base, t.broadcastId()));
        endpoints.put(
                "PATCH " + base,
                t ->
                        json(patch(base, t.broadcastId()), "{\"title\":\"바꾼 제목\"}")
                                .param("version", String.valueOf(t.version())));
        endpoints.put("GET " + base + "/products", t -> get(base + "/products", t.broadcastId()));
        endpoints.put(
                "POST " + base + "/products",
                t ->
                        json(
                                post(base + "/products", t.broadcastId()),
                                "{\"productId\":2,\"expectedVersion\":" + t.version() + "}"));
        endpoints.put(
                "PUT " + base + "/products/order",
                t ->
                        json(
                                put(base + "/products/order", t.broadcastId()),
                                "{\"linkIds\":["
                                        + t.linkId()
                                        + "],\"expectedVersion\":"
                                        + t.version()
                                        + "}"));
        endpoints.put("GET " + promotions, t -> get(promotions, t.broadcastId()));
        endpoints.put(
                "POST " + promotions,
                t ->
                        json(
                                        post(promotions, t.broadcastId()),
                                        "{\"type\":\"ANNOUNCEMENT\",\"title\":\"공지\",\"attributes\":{}}")
                                .header("Idempotency-Key", UUID.randomUUID().toString()));
        endpoints.put(
                "POST " + base + "/start",
                t ->
                        post(base + "/start", t.broadcastId())
                                .param("expectedVersion", String.valueOf(t.version())));
        endpoints.put(
                "POST " + promotions + "/{promotionId}/open",
                t -> post(promotions + "/{promotionId}/open", t.broadcastId(), t.promotionId()));
        endpoints.put(
                "POST " + promotions + "/{promotionId}/close",
                t -> post(promotions + "/{promotionId}/close", t.broadcastId(), t.promotionId()));
        endpoints.put(
                "DELETE " + base + "/products/{linkId}",
                t ->
                        delete(base + "/products/{linkId}", t.broadcastId(), t.linkId())
                                .param("expectedVersion", String.valueOf(t.version())));
        endpoints.put("POST " + base + "/end", t -> post(base + "/end", t.broadcastId()));
        return endpoints;
    }

    @Test
    @DisplayName("방송 ID 를 받는 모든 판매자 매핑이 아래 소유자 검증 목록에 있다")
    void coversEverySellerBroadcastMapping() {
        Set<String> declared = new TreeSet<>();
        mappings.getHandlerMethods()
                .keySet()
                .forEach(
                        info -> {
                            for (String pattern : info.getPatternValues()) {
                                if (!pattern.startsWith("/v1/seller/broadcasts/{")) continue;
                                info.getMethodsCondition()
                                        .getMethods()
                                        .forEach(method -> declared.add(method + " " + pattern));
                            }
                        });

        assertThat(declared).isEqualTo(new TreeSet<>(endpoints().keySet()));
    }

    @Test
    @DisplayName("남의 방송에 대한 모든 관리 API 는 없는 방송과 같은 404 이고 아무것도 바꾸지 않는다")
    void strangerGetsSameNotFoundAsMissingBroadcast() throws Exception {
        long id = create(owner, UUID.randomUUID().toString()).get("id").asLong();
        link(owner, id, 1);
        createPromotion(owner, id);

        // 준비 중과 진행 중 모두에서 거절한다.
        for (String state : List.of("PREPARING", "LIVE")) {
            Map<String, Object> before = snapshot(id);
            assertThat(before.get("status")).isEqualTo(state);
            for (var endpoint : endpoints().entrySet()) {
                Target target = target(id);
                var foreign = call(stranger, endpoint.getValue().apply(target));
                var missing =
                        call(
                                stranger,
                                endpoint.getValue()
                                        .apply(
                                                new Target(
                                                        MISSING,
                                                        target.version(),
                                                        target.linkId(),
                                                        target.promotionId())));
                assertThat(foreign.status()).as(state + " " + endpoint.getKey()).isEqualTo(404);
                assertThat(missing.status()).as(endpoint.getKey()).isEqualTo(404);
                assertThat(foreign.body().at("/error/code"))
                        .isEqualTo(missing.body().at("/error/code"));
                assertThat(foreign.body().at("/error/message"))
                        .isEqualTo(missing.body().at("/error/message"));
                assertThat(foreign.body().get("data").isNull()).isTrue();
            }
            assertThat(snapshot(id)).isEqualTo(before);
            if (state.equals("PREPARING")) {
                assertThat(
                                call(
                                                owner,
                                                endpoints()
                                                        .get(
                                                                "POST /v1/seller/broadcasts/{id}/start")
                                                        .apply(target(id)))
                                        .status())
                        .isEqualTo(200);
            }
        }
        // 경로 값을 16진수로 써도 변환된 ID 로 소유자를 확인한다.
        String hex = "/v1/seller/broadcasts/0x" + Long.toHexString(id);
        assertThat(call(owner, get(hex)).status()).isEqualTo(200);
        assertThat(call(stranger, get(hex)).status()).isEqualTo(404);
        assertThat(call(stranger, post(hex + "/end")).status()).isEqualTo(404);
        assertThat(snapshot(id).get("status")).isEqualTo("LIVE");
    }

    @Test
    @DisplayName("같은 요청들이 소유자에게는 성공해 404 가 소유자 검사 때문임을 확인한다")
    void ownerCanUseEveryEndpoint() throws Exception {
        long id = create(owner, UUID.randomUUID().toString()).get("id").asLong();
        link(owner, id, 1);
        createPromotion(owner, id);

        for (var endpoint : endpoints().entrySet()) {
            Target target = target(id);
            // 정렬 요청은 현재 연결 전체의 순열이어야 해서 추가 연결을 먼저 해제한다.
            if (endpoint.getKey().equals("PUT /v1/seller/broadcasts/{id}/products/order"))
                jdbc.update(
                        "DELETE FROM broadcast_product WHERE broadcast_id = ? AND id <> ?",
                        id,
                        target.linkId());
            // 진행 중에는 마지막 상품을 해제할 수 없으므로 하나를 더 연결한다.
            if (endpoint.getKey().equals("DELETE /v1/seller/broadcasts/{id}/products/{linkId}")) {
                link(owner, id, 2);
                target = target(id);
            }
            var response = call(owner, endpoint.getValue().apply(target));
            assertThat(response.status())
                    .as(endpoint.getKey() + " " + response.body())
                    .isIn(200, 201, 204);
        }
        assertThat(snapshot(id).get("status")).isEqualTo("ENDED");
    }

    @Test
    @DisplayName("관리 목록은 본인 방송과 소유자 없는 기존 방송만 보여 주고 상태 필터·페이지를 유지한다")
    void listsOwnAndOwnerlessBroadcasts() throws Exception {
        long mine = create(owner, UUID.randomUUID().toString()).get("id").asLong();
        long theirs = create(stranger, UUID.randomUUID().toString()).get("id").asLong();
        long shared = create(owner, UUID.randomUUID().toString()).get("id").asLong();
        disown(shared);

        assertThat(listed(owner, "")).containsExactly(shared, mine);
        assertThat(listed(stranger, "")).containsExactly(shared, theirs);
        assertThat(listed(owner, "&status=PREPARING")).containsExactlyInAnyOrder(shared, mine);
        assertThat(listed(stranger, "&status=PREPARING")).containsExactlyInAnyOrder(shared, theirs);
        for (String status : List.of("LIVE", "ENDED")) {
            jdbc.update(
                    "UPDATE broadcast SET status = ?, started_at = CURRENT_TIMESTAMP,"
                            + " ended_at = CURRENT_TIMESTAMP",
                    status);
            assertThat(listed(owner, "&status=" + status)).containsExactlyInAnyOrder(shared, mine);
            assertThat(listed(stranger, "&status=" + status))
                    .containsExactlyInAnyOrder(shared, theirs);
        }
        JsonNode page = call(owner, get("/v1/seller/broadcasts?size=1&page=1")).body().get("data");
        assertThat(page.get("totalElements").asLong()).isEqualTo(2);
        assertThat(page.at("/content/0/id").asLong()).isEqualTo(mine);
    }

    @Test
    @DisplayName("소유자 없는 기존 방송은 지금처럼 어느 판매자나 관리하고 끌 수 있다")
    void ownerlessBroadcastRemainsShared() throws Exception {
        long id = create(owner, UUID.randomUUID().toString()).get("id").asLong();
        disown(id);

        assertThat(call(stranger, get("/v1/seller/broadcasts/" + id)).status()).isEqualTo(200);
        link(stranger, id, 1);
        createPromotion(stranger, id);
        for (String key :
                List.of(
                        "PATCH /v1/seller/broadcasts/{id}",
                        "GET /v1/seller/broadcasts/{id}/products",
                        "GET /v1/seller/broadcasts/{broadcastId}/promotions",
                        "POST /v1/seller/broadcasts/{id}/start",
                        "POST /v1/seller/broadcasts/{broadcastId}/promotions/{promotionId}/open")) {
            assertThat(call(stranger, endpoints().get(key).apply(target(id))).status())
                    .as(key)
                    .isEqualTo(200);
        }
        assertThat(call(owner, post("/v1/seller/broadcasts/{id}/end", id)).status()).isEqualTo(200);
        assertThat(sellerOf(id)).isNull();
    }

    @Test
    @DisplayName("소유자는 등록 JWT 의 회원이고 다른 판매자가 같은 등록 키를 쓰면 409 다")
    void registrationKeyBelongsToOwner() throws Exception {
        String key = UUID.randomUUID().toString();
        BroadcastInput input = input(key);
        JsonNode created = register(owner, key, input).body().get("data");
        long id = created.get("id").asLong();
        assertThat(sellerOf(id)).isEqualTo(JwtTestTokens.SELLER);
        assertThat(register(owner, key, input).body().at("/data/id").asLong()).isEqualTo(id);

        var foreign = register(stranger, key, input);
        assertThat(foreign.status()).isEqualTo(409);
        assertThat(foreign.body().at("/error/code").asText()).isEqualTo("CONFLICT");
        assertThat(foreign.body().get("data").isNull()).isTrue();
        assertThat(register(stranger, key, input(UUID.randomUUID().toString())).status())
                .isEqualTo(409);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM broadcast WHERE request_key = ?",
                                Integer.class,
                                key))
                .isEqualTo(1);
        assertThat(sellerOf(id)).isEqualTo(JwtTestTokens.SELLER);
        // 소유자 없는 기존 방송의 등록 키는 지금처럼 같은 요청이면 기존 방송을 돌려준다.
        disown(id);
        assertThat(register(stranger, key, input).body().at("/data/id").asLong()).isEqualTo(id);
        assertThat(sellerOf(id)).isNull();
    }

    @Test
    @DisplayName("두 판매자가 같은 등록 키로 동시에 등록하면 한 명만 성공하고 다른 한 명은 409 다")
    void concurrentRegistrationKeepsOneOwner() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 5; round++) {
                String key = UUID.randomUUID().toString();
                BroadcastInput input = input(key);
                CountDownLatch together = new CountDownLatch(1);
                List<Future<String>> results = new ArrayList<>();
                for (String seller : List.of(JwtTestTokens.SELLER, JwtTestTokens.MEMBER_B)) {
                    results.add(
                            executor.submit(
                                    () -> {
                                        together.await();
                                        try {
                                            broadcasts.register(seller, key, input);
                                            return seller;
                                        } catch (BusinessException rejected) {
                                            assertThat(rejected.errorCode())
                                                    .isEqualTo(ErrorCode.CONFLICT);
                                            return null;
                                        }
                                    }));
                }
                together.countDown();
                List<String> winners = new ArrayList<>();
                for (Future<String> result : results)
                    if (result.get() != null) winners.add(result.get());
                assertThat(winners).hasSize(1);
                assertThat(
                                jdbc.queryForList(
                                        "SELECT seller_id FROM broadcast WHERE request_key = ?",
                                        String.class,
                                        key))
                        .containsExactlyElementsOf(winners);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("관리·공개 응답과 방송 이벤트 어디에도 소유자를 노출하지 않는다")
    void neverExposesOwner() throws Exception {
        String key = UUID.randomUUID().toString();
        var created = register(owner, key, input(key));
        long id = created.body().at("/data/id").asLong();
        link(owner, id, 1);
        call(owner, endpoints().get("POST /v1/seller/broadcasts/{id}/start").apply(target(id)));
        call(owner, post("/v1/seller/broadcasts/{id}/end", id));

        List<String> outputs = new ArrayList<>();
        outputs.add(created.body().toString());
        for (String path :
                List.of(
                        "/v1/seller/broadcasts",
                        "/v1/seller/broadcasts/" + id,
                        "/v1/broadcasts",
                        "/v1/broadcasts/" + id))
            outputs.add(call(owner, get(path)).body().toString());
        List<String> events = jdbc.queryForList("SELECT payload FROM event_outbox", String.class);
        assertThat(events).hasSizeGreaterThanOrEqualTo(3);
        outputs.addAll(events);

        assertThat(outputs)
                .allSatisfy(
                        output ->
                                assertThat(output)
                                        .doesNotContain("sellerId", "seller_id")
                                        .doesNotContain(JwtTestTokens.SELLER));
    }

    private record Response(int status, JsonNode body) {}

    private Response call(String bearer, MockHttpServletRequestBuilder request) throws Exception {
        var response =
                mvc.perform(request.header("Authorization", bearer)).andReturn().getResponse();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        return new Response(
                response.getStatus(),
                body.isEmpty() ? mapper.createObjectNode() : mapper.readTree(body));
    }

    private static MockHttpServletRequestBuilder json(
            MockHttpServletRequestBuilder request, String body) {
        return request.contentType("application/json").content(body);
    }

    private static BroadcastInput input(String name) {
        String arn = "arn:aws:ivs:ap-northeast-2:1:channel/" + name;
        return new BroadcastInput(
                "방송 " + name.substring(0, 8),
                Instant.parse("2026-01-01T00:00:00Z"),
                arn,
                IvsConfiguration.stubPlaybackUrl(arn));
    }

    private Response register(String bearer, String key, BroadcastInput input) throws Exception {
        return call(
                bearer,
                json(post("/v1/seller/broadcasts"), mapper.writeValueAsString(input))
                        .header("Idempotency-Key", key));
    }

    private JsonNode create(String bearer, String key) throws Exception {
        var response = register(bearer, key, input(key));
        assertThat(response.status()).isEqualTo(201);
        return response.body().get("data");
    }

    private void link(String bearer, long id, long productId) throws Exception {
        var response =
                call(
                        bearer,
                        json(
                                post("/v1/seller/broadcasts/{id}/products", id),
                                "{\"productId\":"
                                        + productId
                                        + ",\"expectedVersion\":"
                                        + broadcasts.get(id).getVersion()
                                        + "}"));
        assertThat(response.status()).isEqualTo(201);
    }

    private void createPromotion(String bearer, long id) throws Exception {
        var request =
                endpoints()
                        .get("POST /v1/seller/broadcasts/{broadcastId}/promotions")
                        .apply(target(id));
        assertThat(call(bearer, request).status()).isEqualTo(201);
    }

    private Target target(long id) {
        return new Target(
                id,
                broadcasts.get(id).getVersion(),
                firstId("broadcast_product", id),
                firstId("broadcast_promotion", id));
    }

    private long firstId(String table, long broadcastId) {
        Long id =
                jdbc.queryForObject(
                        "SELECT MIN(id) FROM " + table + " WHERE broadcast_id = ?",
                        Long.class,
                        broadcastId);
        return id == null ? 1 : id;
    }

    private Map<String, Object> snapshot(long id) {
        Map<String, Object> state =
                new LinkedHashMap<>(
                        jdbc.queryForMap(
                                "SELECT title, status, version FROM broadcast WHERE id = ?", id));
        state.put(
                "links",
                jdbc.queryForList(
                        "SELECT product_id, position FROM broadcast_product WHERE broadcast_id = ?"
                                + " ORDER BY id",
                        id));
        state.put(
                "promotions",
                jdbc.queryForList(
                        "SELECT status FROM broadcast_promotion WHERE broadcast_id = ? ORDER BY id",
                        id));
        return state;
    }

    private List<Long> listed(String bearer, String query) throws Exception {
        JsonNode content =
                call(bearer, get("/v1/seller/broadcasts?size=100" + query))
                        .body()
                        .at("/data/content");
        List<Long> ids = new ArrayList<>();
        content.forEach(row -> ids.add(row.get("id").asLong()));
        return ids;
    }

    private void disown(long id) {
        jdbc.update("UPDATE broadcast SET seller_id = NULL WHERE id = ?", id);
    }

    private String sellerOf(long id) {
        return jdbc.queryForObject(
                "SELECT seller_id FROM broadcast WHERE id = ?", String.class, id);
    }
}
