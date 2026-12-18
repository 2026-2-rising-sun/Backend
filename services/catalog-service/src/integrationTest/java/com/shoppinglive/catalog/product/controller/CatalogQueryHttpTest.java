package com.shoppinglive.catalog.product.controller;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.catalog.client.commercecore.CoreSkuClient;
import com.shoppinglive.catalog.client.commercecore.HttpSalesInfoClient;
import com.shoppinglive.catalog.client.commercecore.SalesInfo;
import com.shoppinglive.catalog.client.commercecore.SalesStatus;
import com.shoppinglive.catalog.product.entity.ProductCategory;
import com.shoppinglive.catalog.product.repository.ProductRepository;
import com.shoppinglive.catalog.product.service.CoreSkuSync;
import com.shoppinglive.catalog.product.service.SkuChangeService;
import com.shoppinglive.catalog.ranking.ProductViewCounter;
import com.shoppinglive.catalog.ranking.ViewRanking;
import com.shoppinglive.catalog.sales.repository.ProductSalesRepository;
import com.shoppinglive.catalog.search.FullIndexer;
import com.shoppinglive.catalog.search.PartialIndexer;
import com.shoppinglive.catalog.security.CatalogSecuritySupport;
import com.shoppinglive.common.security.test.JwtTestTokens;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 공개 목록 API 를 Nori 가 있는 실제 ES 로 확인한다. {@code CATALOG_TEST_ES_URL} 이 가리키는 ES 의 products_* 인덱스를 지우고
 * 쓴다. 색인 주기를 기다리지 않도록 데이터를 넣은 뒤 {@link #indexed()} 로 전체 색인을 돌리고 조회한다.
 */
@Tag("elasticsearch")
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:catalog_query;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "catalog.search.enabled=true",
            "catalog.search.partial.initial-delay=1h",
            "catalog.search.full.initial-delay=1h",
            "catalog.core-sku-sync.initial-delay=1h"
        })
@AutoConfigureMockMvc
class CatalogQueryHttpTest extends CatalogSecuritySupport {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired ProductRepository products;
    @Autowired ProductSalesRepository sales;
    @Autowired JdbcTemplate jdbc;
    @Autowired FullIndexer fullIndexer;
    @Autowired PartialIndexer partialIndexer;
    @Autowired CoreSkuSync coreSkuSync;
    @Autowired SkuChangeService skuChanges;
    @Autowired ElasticsearchClient client;
    @Autowired ProductViewCounter views;
    @Autowired ViewRanking ranking;
    @MockitoBean HttpSalesInfoClient commerce;
    @MockitoBean CoreSkuClient core;

    @DynamicPropertySource
    static void elasticsearch(DynamicPropertyRegistry registry) {
        registry.add("spring.elasticsearch.uris", () -> System.getenv("CATALOG_TEST_ES_URL"));
    }

    @BeforeEach
    void prepare() throws IOException {
        deleteProductIndices();
    }

    @AfterEach
    void clean() throws IOException {
        verifyNoInteractions(commerce);
        for (String table :
                List.of(
                        "product_sales",
                        "sku_option_value",
                        "product_option_value",
                        "product_option",
                        "display_sku",
                        "product_display_history")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM product_view_hourly");
        jdbc.update("DELETE FROM product_view_score");
        jdbc.update("DELETE FROM index_task");
        products.deleteAll();
        deleteProductIndices();
    }

    /** ES 8 은 와일드카드 삭제를 막으므로 이름을 조회해 지운다. */
    private void deleteProductIndices() throws IOException {
        var names =
                List.copyOf(
                        client.indices()
                                .get(g -> g.index("products_*").allowNoIndices(true))
                                .result()
                                .keySet());
        if (!names.isEmpty()) client.indices().delete(d -> d.index(names));
    }

    /** 지금 Catalog DB 로 검색 인덱스를 다시 만든다. */
    private void indexed() {
        fullIndexer.rebuild();
    }

    /** 쌓인 색인 작업을 처리하고 ES 에서 바로 찾을 수 있게 한다. 처리한 상품 수를 반환한다. */
    private int partiallyIndexed() throws IOException {
        int done = partialIndexer.indexOnce();
        client.indices().refresh(r -> r.index("products"));
        return done;
    }

    @Test
    @DisplayName("전체 상품 검색·상태 필터와 가격 동률 페이지는 누락·중복 없이 이어진다")
    void filtersAndPricePagesCoverAllMatches() throws Exception {
        List<Long> expected = new ArrayList<>();
        for (int i = 0; i < 9; i++)
            expected.add(
                    product(
                            "검색 니트 " + i,
                            (i / 3 + 1) * 100L,
                            SalesStatus.ON_SALE,
                            JwtTestTokens.SELLER));
        product("검색 비공개", 100, SalesStatus.PRIVATE, JwtTestTokens.SELLER);
        product("검색 품절", 100, SalesStatus.SOLD_OUT, JwtTestTokens.SELLER);
        product("다른 상품", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        indexed();
        for (String sort : List.of("PRICE_ASC", "PRICE_DESC", "LATEST")) {
            List<Long> actual = new ArrayList<>();
            String cursor = "";
            do {
                JsonNode data = listing("검색", "ON_SALE", sort, cursor);
                data.path("items")
                        .forEach(
                                item -> {
                                    actual.add(item.path("productId").asLong());
                                    assertThat(item.path("available").isIntegralNumber()).isTrue();
                                    assertThat(item.path("available").intValue()).isEqualTo(1);
                                    assertThat(item.path("salesStatus").asText())
                                            .isEqualTo("ON_SALE");
                                    assertThat(item.path("purchasable").asBoolean()).isTrue();
                                });
                cursor = data.path("nextCursor").asText("");
                if (!data.path("hasNext").asBoolean()) break;
                assertThat(cursor).isNotBlank();
            } while (actual.size() < 20);
            if (!sort.equals("PRICE_ASC")) java.util.Collections.reverse(expected);
            assertThat(actual).containsExactlyElementsOf(expected);
            if (!sort.equals("PRICE_ASC")) java.util.Collections.reverse(expected);
        }
    }

    @Test
    @DisplayName("검색어 단어가 모두 들어간 상품만 찾고, 조사와 띄어쓰기가 달라도 찾으며 비슷한 다른 단어는 찾지 않는다")
    void searchesProductNamesByMorphemes() throws Exception {
        long shoes = product("남성 러닝 운동화", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long sportswear = product("남성 운동복 세트", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long earphones = product("무선 이어폰 화이트", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long serum = product("수분 세럼 50ml", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        product("럼 레이즌 초콜릿", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        product("겨울 코트", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        indexed();

        assertThat(ids(listing("운동화를", "ON_SALE", "LATEST", "").path("items")))
                .containsExactly(shoes);
        assertThat(ids(listing("남성 운동화", "ON_SALE", "LATEST", "").path("items")))
                .containsExactly(shoes);
        assertThat(ids(listing("운동", "ON_SALE", "LATEST", "").path("items")))
                .containsExactlyInAnyOrder(shoes, sportswear);
        assertThat(ids(listing("무선이어폰", "ON_SALE", "LATEST", "").path("items")))
                .containsExactly(earphones);
        assertThat(ids(listing("세럼", "ON_SALE", "LATEST", "").path("items")))
                .containsExactly(serum);
        assertThat(ids(listing("남성 코트", "ON_SALE", "LATEST", "").path("items"))).isEmpty();
    }

    @Test
    @DisplayName("동의어 사전의 한글, 영어, 다른 표기로 검색해도 같은 상품을 찾고, 사전 단어의 일부로는 찾지 않는다")
    void searchesSynonyms() throws Exception {
        long shirt = product("남성 옥스포드 셔츠", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long sneakers = product("캔버스 스니커즈", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long jeans = product("와이드 데님 팬츠", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long sunscreen = product("썬크림 SPF50", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long mug = product("흰색 머그컵", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        product("두루마리 화장지 30롤", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        product("겨울 코트", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        indexed();

        assertThat(ids(listing("shirts", "ON_SALE", "LATEST", "").path("items")))
                .containsExactly(shirt);
        assertThat(ids(listing("운동화", "ON_SALE", "LATEST", "").path("items")))
                .containsExactly(sneakers);
        assertThat(ids(listing("청바지", "ON_SALE", "LATEST", "").path("items")))
                .containsExactly(jeans);
        assertThat(ids(listing("선크림", "ON_SALE", "LATEST", "").path("items")))
                .containsExactly(sunscreen);
        assertThat(ids(listing("white 머그", "ON_SALE", "LATEST", "").path("items")))
                .containsExactly(mug);
        assertThat(ids(listing("화장", "ON_SALE", "LATEST", "").path("items"))).isEmpty();
    }

    @Test
    @DisplayName("검색어의 특수문자는 오류 없이 무시하고 대소문자를 구분하지 않는다")
    void ignoresSymbolsAndCase() throws Exception {
        long match = product("SALE 니트", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        product("코트", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        indexed();

        assertThat(ids(listing(" sale %_! ", "ON_SALE", "LATEST", "").path("items")))
                .containsExactly(match);
    }

    @Test
    @DisplayName("다른 검색·상태·정렬에 커서를 재사용하거나 잘못된 조건을 보내면 입력 오류다")
    void rejectsChangedOrMalformedConditions() throws Exception {
        for (int i = 0; i < 4; i++) product("니트", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        indexed();
        String cursor = listing("니트", "ON_SALE", "PRICE_ASC", "").path("nextCursor").asText();
        for (String q : List.of("다른 검색", "x".repeat(101)))
            mvc.perform(
                            get("/v1/products")
                                    .param("q", q)
                                    .param("status", "ON_SALE")
                                    .param("sort", "PRICE_ASC")
                                    .param("cursor", cursor))
                    .andExpect(status().isBadRequest());
        for (String invalid : List.of("PRIVATE", "UNKNOWN", "WRONG"))
            mvc.perform(get("/v1/products").param("status", invalid))
                    .andExpect(status().isBadRequest());
        mvc.perform(
                        get("/v1/products")
                                .param("q", "니트")
                                .param("sort", "PRICE_DESC")
                                .param("cursor", cursor))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/v1/products").param("sort", "LATEST").param("cursor", "broken"))
                .andExpect(status().isBadRequest());
        String excessiveTime =
                java.util.Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(
                                mapper.writeValueAsBytes(
                                        java.util.Map.of(
                                                "fingerprint",
                                                "니트\nON_SALE\nPRICE_ASC",
                                                "createdAt",
                                                "+1000000000-12-31T23:59:59.999999999Z",
                                                "id",
                                                1,
                                                "price",
                                                100)));
        mvc.perform(
                        get("/v1/products")
                                .param("q", "니트")
                                .param("status", "ON_SALE")
                                .param("sort", "PRICE_ASC")
                                .param("cursor", excessiveTime))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/v1/products").param("sort", "LATEST").param("cursor", "bnVsbA"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/v1/products").param("sort", "WRONG")).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("검색·상태·정렬 목록은 재고 0과 판매 상태를 보존하고 Core 확인 진입을 허용한다")
    void filteredZeroStockPreservesStatusAndPreventsPurchase() throws Exception {
        for (SalesStatus state : List.of(SalesStatus.ON_SALE, SalesStatus.SOLD_OUT)) {
            long id = product("재고 확인 " + state, 100, state, JwtTestTokens.SELLER);
            jdbc.update("UPDATE display_sku SET available = 0 WHERE product_id = ?", id);
            indexed();
            for (String sort : List.of("LATEST", "PRICE_ASC", "PRICE_DESC")) {
                JsonNode items = listing("재고 확인", state.name(), sort, "").path("items");
                assertThat(items.size()).isEqualTo(1);
                JsonNode item = items.get(0);
                assertThat(item.path("productId").asLong()).isEqualTo(id);
                assertThat(item.path("available").isIntegralNumber()).isTrue();
                assertThat(item.path("available").intValue()).isZero();
                assertThat(item.path("salesStatus").asText()).isEqualTo(state.name());
                assertThat(item.path("purchasable").asBoolean()).isTrue();
            }
        }
    }

    @Test
    @DisplayName("조건을 모두 생략한 목록은 sort=LATEST와 같은 페이지와 커서를 반환하고 이전 형식 커서는 거부한다")
    void omittedConditionsMatchLatestAndRejectLegacyCursor() throws Exception {
        for (int i = 0; i < 3; i++)
            product("상품 " + i, 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        indexed();
        String bare = page(get("/v1/products").param("size", "2"));
        assertThat(bare)
                .isEqualTo(page(get("/v1/products").param("sort", "LATEST").param("size", "2")));
        String cursor = mapper.readTree(bare).path("data").path("nextCursor").asText();
        assertThat(page(get("/v1/products").param("cursor", cursor).param("size", "2")))
                .isEqualTo(
                        page(
                                get("/v1/products")
                                        .param("sort", "LATEST")
                                        .param("cursor", cursor)
                                        .param("size", "2")));
        // 삭제한 기존 목록 경로의 커서 형식: Base64URL("<createdAt>_<id>")
        String legacy =
                java.util.Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString("2026-10-26T00:00:00Z_1".getBytes(UTF_8));
        mvc.perform(get("/v1/products").param("cursor", legacy))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }

    @Test
    @DisplayName("가격 범위는 대표 가격이 양 끝 값을 포함해 범위 안인 상품만 찾고 검색어, 정렬, 커서와 함께 쓴다")
    void filtersByPriceRange() throws Exception {
        long cheap = product("니트 A", 1000, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long low = product("니트 B", 2000, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long mid = product("니트 C", 2500, SalesStatus.SOLD_OUT, JwtTestTokens.SELLER);
        long high = product("니트 D", 3000, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long expensive = product("니트 E", 4000, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        product("코트", 2500, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        indexed();

        JsonNode first = priced("니트", "2000", "3000", "PRICE_ASC", null);
        assertThat(ids(first.path("items"))).containsExactly(low, mid);
        JsonNode second =
                priced("니트", "2000", "3000", "PRICE_ASC", first.path("nextCursor").asText());
        assertThat(ids(second.path("items"))).containsExactly(high);
        assertThat(second.path("hasNext").asBoolean()).isFalse();

        assertThat(ids(priced("니트", "3000", null, "PRICE_ASC", null).path("items")))
                .containsExactly(high, expensive);
        assertThat(ids(priced("니트", null, "1000", "PRICE_ASC", null).path("items")))
                .containsExactly(cheap);
        assertThat(ids(priced("니트", "2500", "2500", "PRICE_ASC", null).path("items")))
                .containsExactly(mid);

        // 다른 가격 범위나 가격 범위가 없는 조건에 커서를 쓰면 입력 오류다.
        String cursor = first.path("nextCursor").asText();
        for (String[] range : new String[][] {{"2000", "4000"}, {null, null}}) {
            var request =
                    get("/v1/products")
                            .param("q", "니트")
                            .param("sort", "PRICE_ASC")
                            .param("cursor", cursor)
                            .param("size", "2");
            if (range[0] != null) request.param("minPrice", range[0]).param("maxPrice", range[1]);
            mvc.perform(request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        }
    }

    @Test
    @DisplayName("상세 조회는 랭킹 조회수로 쌓이고, 랭킹순은 최근 7일 조회수가 많은 순이며 같으면 최신 상품이 먼저다")
    void ranksByRecentDetailViews() throws Exception {
        long knit = product("니트", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long coat = product("코트", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long scarf = product("목도리", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long gloves = product("장갑", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);

        // 정상 응답만 센다. 없는 상품의 404 는 세지 않는다.
        for (int i = 0; i < 2; i++)
            mvc.perform(get("/v1/products/{id}", knit)).andExpect(status().isOk());
        mvc.perform(get("/v1/products/{id}", 999_999L)).andExpect(status().isNotFound());
        views.flush();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COALESCE(SUM(views), 0) FROM product_view_hourly WHERE product_id = ?",
                                Long.class,
                                knit))
                .isEqualTo(2);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM product_view_hourly WHERE product_id = 999999",
                                Long.class))
                .isZero();

        jdbc.update(
                "INSERT INTO product_view_hourly (product_id, hour_start, views) VALUES (?, ?, 5)",
                coat,
                java.sql.Timestamp.from(
                        java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS)));
        ranking.recalculate();
        indexed();

        JsonNode first = listing("", null, "RANKING", "");
        assertThat(ids(first.path("items"))).containsExactly(coat, knit);
        JsonNode second = listing("", null, "RANKING", first.path("nextCursor").asText());
        assertThat(ids(second.path("items"))).containsExactly(gloves, scarf);
        assertThat(second.path("hasNext").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("카테고리는 검색·상태·정렬과 함께 적용되고 미분류 상품은 카테고리 필터에서 빠진다")
    void categoryCombinesWithSearchSortAndCursor() throws Exception {
        List<Long> expected = new ArrayList<>();
        for (int i = 0; i < 5; i++)
            expected.add(
                    product(
                            "니트 " + i,
                            (i / 2 + 1) * 100L,
                            SalesStatus.ON_SALE,
                            JwtTestTokens.SELLER,
                            ProductCategory.FASHION));
        product("니트 뷰티", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER, ProductCategory.BEAUTY);
        product("코트", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER, ProductCategory.FASHION);
        long unclassified = product("니트 미분류", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        indexed();
        List<Long> actual = new ArrayList<>();
        String cursor = "";
        String firstCursor = null;
        do {
            JsonNode data = mapper.readTree(page(categoryListing("FASHION", cursor))).path("data");
            data.path("items")
                    .forEach(
                            item -> {
                                actual.add(item.path("productId").asLong());
                                assertThat(item.path("category").asText()).isEqualTo("FASHION");
                            });
            if (!data.path("hasNext").asBoolean()) break;
            cursor = data.path("nextCursor").asText();
            if (firstCursor == null) firstCursor = cursor;
        } while (actual.size() < 10);
        assertThat(actual).containsExactlyElementsOf(expected);

        JsonNode all = listing("니트", "ON_SALE", "LATEST", "");
        assertThat(all.path("items").get(0).path("productId").asLong()).isEqualTo(unclassified);
        assertThat(all.path("items").get(0).path("category").isNull()).isTrue();
        mvc.perform(categoryListing("BEAUTY", firstCursor)).andExpect(status().isBadRequest());
        mvc.perform(categoryListing(null, firstCursor)).andExpect(status().isBadRequest());
        for (String invalid : List.of("WRONG", "0"))
            mvc.perform(categoryListing(invalid, ""))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }

    @Test
    @DisplayName("브랜드·세일·오늘출발 필터는 단독·조합으로 걸어도 커서가 이어지고 조건이 다른 커서는 400이다")
    void brandOnSaleAndDeliveryTypeFilterWithCursor() throws Exception {
        List<Long> expected = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            long id = product("니트 " + i, 1000, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
            benefit(id, "나이키", 2000, "TODAY");
            expected.add(id);
        }
        benefit(
                product("니트 다른 브랜드", 1000, SalesStatus.ON_SALE, JwtTestTokens.SELLER),
                "아디다스",
                2000,
                "TODAY");
        benefit(
                product("니트 정가 같음", 1000, SalesStatus.ON_SALE, JwtTestTokens.SELLER),
                "나이키",
                1000,
                "TODAY");
        benefit(
                product("니트 새벽", 1000, SalesStatus.ON_SALE, JwtTestTokens.SELLER),
                "나이키",
                2000,
                "DAWN");
        long plain = product("니트 속성 없음", 1000, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        indexed();

        JsonNode nike = filtered(Map.of("brand", "나이키"), "").path("items");
        assertThat(nike).hasSize(2);
        nike.forEach(item -> assertThat(item.path("brandName").asText()).isEqualTo("나이키"));
        assertThat(allIds(Map.of("brand", "나이키", "onSale", "true", "deliveryType", "TODAY")))
                .containsExactlyInAnyOrderElementsOf(expected);
        assertThat(allIds(Map.of("onSale", "true"))).hasSize(5);
        assertThat(allIds(Map.of("deliveryType", "TODAY"))).hasSize(5).doesNotContain(plain);
        assertThat(allIds(Map.of())).hasSize(7);

        Map<String, String> all = Map.of("brand", "나이키", "onSale", "true", "deliveryType", "TODAY");
        String cursor = filtered(all, "").path("nextCursor").asText();
        for (Map<String, String> other :
                List.of(
                        Map.of("brand", "나이키", "onSale", "true"),
                        Map.of("brand", "아디다스", "onSale", "true", "deliveryType", "TODAY"),
                        Map.<String, String>of()))
            mvc.perform(filteredRequest(other, cursor)).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("복수 SKU 상품은 재고가 있는 SKU의 최저가와 재고 합으로 한 줄이 되고, 모두 품절이면 전체 최저가다")
    void multipleSkusAreShownByRepresentativeValues() throws Exception {
        long bundle = product("니트 묶음", 300, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        sku(bundle, 100, 2);
        sku(bundle, 50, 0);
        List<Long> singles = new ArrayList<>();
        for (int i = 0; i < 2; i++)
            singles.add(product("니트 단일 " + i, 200, SalesStatus.ON_SALE, JwtTestTokens.SELLER));
        indexed();

        JsonNode items = listing("니트", "ON_SALE", "PRICE_ASC", "").path("items");
        assertThat(ids(items)).containsExactly(bundle, singles.get(0));
        assertThat(items.get(0).path("price").asLong()).isEqualTo(100);
        assertThat(items.get(0).path("available").asInt()).isEqualTo(3);
        assertThat(items.get(0).path("salesStatus").asText()).isEqualTo("ON_SALE");
        assertSameAsDetail(items.get(0));

        jdbc.update("UPDATE display_sku SET available = 0 WHERE product_id = ?", bundle);
        jdbc.update("UPDATE product SET publication_status = 'SOLD_OUT' WHERE id = ?", bundle);
        indexed();

        assertThat(ids(listing("니트", "ON_SALE", "PRICE_ASC", "").path("items")))
                .containsExactlyElementsOf(singles);
        JsonNode soldOut = listing("니트", "SOLD_OUT", "PRICE_ASC", "").path("items");
        assertThat(ids(soldOut)).containsExactly(bundle);
        assertThat(soldOut.get(0).path("price").asLong()).isEqualTo(50);
        assertThat(soldOut.get(0).path("available").asInt()).isZero();
        assertSameAsDetail(soldOut.get(0));
    }

    private void assertSameAsDetail(JsonNode item) throws Exception {
        JsonNode detail =
                mapper.readTree(page(get("/v1/products/" + item.path("productId").asLong())))
                        .path("data");
        for (String field : List.of("price", "available", "salesStatus", "mainImageUrl")) {
            assertThat(item.path(field)).isEqualTo(detail.path(field));
        }
    }

    @Test
    @DisplayName("등록한 상품은 Core 등록을 마치면 목록에 나오고 이름·사진·가격 변경과 삭제가 목록과 검색에 반영된다")
    void followsRegisteredProductInListAndSearch() throws Exception {
        indexed();
        doThrow(new IllegalStateException("Core 중단"))
                .when(core)
                .register(anyLong(), anyLong(), any(), anyLong(), anyInt());
        JsonNode created =
                mapper.readTree(
                                mvc.perform(
                                                multipart("/v1/seller/products/registrations")
                                                        .file(
                                                                json(
                                                                        "{\"name\":\"겨울 니트\",\"description\":\"면\",\"skus\":[{\"price\":19000,\"initialStock\":5}]}"))
                                                        .file(photo(0xFFFFFF))
                                                        .header("X-Idempotency-Key", "key-1")
                                                        .header("Authorization", sellerBearer()))
                                        .andExpect(status().isCreated())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString(UTF_8))
                        .path("data");
        long id = created.path("productId").asLong();
        partiallyIndexed();
        assertThat(listing("", null, "LATEST", "").path("items")).isEmpty();

        doNothing().when(core).register(anyLong(), anyLong(), any(), anyLong(), anyInt());
        coreSkuSync.syncAll();
        assertThat(partiallyIndexed()).isEqualTo(1);
        JsonNode item = listing("니트", "ON_SALE", "LATEST", "").at("/items/0");
        assertThat(item.path("productId").asLong()).isEqualTo(id);
        assertThat(item.path("mainImageUrl")).isEqualTo(created.path("mainImageUrl"));
        assertSameAsDetail(item);

        mvc.perform(
                        multipart(HttpMethod.PATCH, "/v1/seller/products/" + id)
                                .file(json("{\"version\":1,\"name\":\"여름 셔츠\"}"))
                                .file(photo(0x000000))
                                .header("Authorization", sellerBearer()))
                .andExpect(status().isOk());
        mvc.perform(
                        put(
                                        "/v1/seller/products/{id}/skus/{skuId}/price",
                                        id,
                                        created.at("/skus/0/skuId").asLong())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"price\":12000}")
                                .header("Authorization", sellerBearer()))
                .andExpect(status().isNoContent());
        assertThat(partiallyIndexed()).isEqualTo(1);
        assertThat(listing("니트", null, "LATEST", "").path("items")).isEmpty();
        JsonNode changed = priced("셔츠", "12000", "12000", "PRICE_ASC", null).at("/items/0");
        assertThat(changed.path("name").asText()).isEqualTo("여름 셔츠");
        assertThat(changed.path("price").asLong()).isEqualTo(12000);
        assertThat(changed.path("mainImageUrl")).isNotEqualTo(created.path("mainImageUrl"));
        assertSameAsDetail(changed);

        mvc.perform(
                        delete("/v1/seller/products/" + id + "?version=2")
                                .header("Authorization", sellerBearer()))
                .andExpect(status().isNoContent());
        partiallyIndexed();
        assertThat(listing("", null, "LATEST", "").path("items")).isEmpty();
        assertThat(client.count(c -> c.index("products")).count()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM index_task", Long.class)).isZero();
    }

    @Test
    @DisplayName("Core에서 바뀐 가격과 품절 여부로 목록을 찾는다")
    void findsProductsByChangedPriceAndStock() throws Exception {
        long id = product("니트", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        long skuId =
                jdbc.queryForObject(
                        "SELECT sku_id FROM display_sku WHERE product_id = ?", Long.class, id);
        indexed();

        skuChanges.applyPrice(skuId, 300);
        assertThat(partiallyIndexed()).isEqualTo(1);
        assertThat(priced("니트", "100", "100", "PRICE_ASC", null).path("items")).isEmpty();
        assertSameAsDetail(priced("니트", "300", "300", "PRICE_ASC", null).at("/items/0"));

        skuChanges.applyStock(skuId, 0);
        assertThat(partiallyIndexed()).isEqualTo(1);
        assertThat(listing("니트", "ON_SALE", "LATEST", "").path("items")).isEmpty();
        assertSameAsDetail(listing("니트", "SOLD_OUT", "LATEST", "").at("/items/0"));

        skuChanges.applyStock(skuId, 8);
        assertThat(partiallyIndexed()).isEqualTo(1);
        JsonNode restocked = listing("니트", "ON_SALE", "LATEST", "").at("/items/0");
        assertThat(restocked.path("available").asInt()).isEqualTo(8);
        assertSameAsDetail(restocked);
    }

    private static MockMultipartFile json(String body) {
        return new MockMultipartFile("request", "", "application/json", body.getBytes(UTF_8));
    }

    private static MockMultipartFile photo(int color) throws IOException {
        var image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, color);
        var output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return new MockMultipartFile("file", "p.png", "image/png", output.toByteArray());
    }

    @Test
    @DisplayName("비공개, 등록 중, 삭제 상품과 이전 Core 상품은 목록에서 빠지고 판매 중지 상품은 구매만 막는다")
    void hiddenProductsAreExcludedAndPausedProductCannotBePurchased() throws Exception {
        product("숨김 상품", 100, SalesStatus.PRIVATE, JwtTestTokens.SELLER);
        product("등록 중 상품", 100, null, JwtTestTokens.SELLER);
        replica("이전 Core 상품");
        long paused = product("중지 상품", 100, SalesStatus.ON_SALE, JwtTestTokens.SELLER);
        jdbc.update("UPDATE product SET sale_enabled=FALSE WHERE id=?", paused);
        indexed();

        JsonNode items = listing("상품", null, "LATEST", "").path("items");
        assertThat(ids(items)).containsExactly(paused);
        assertThat(items.get(0).path("salesStatus").asText()).isEqualTo("ON_SALE");
        assertThat(items.get(0).path("purchasable").asBoolean()).isFalse();

        // 색인이 반영되기 전에 삭제돼도 응답 때 DB 기준으로 뺀다.
        jdbc.update("UPDATE product SET deleted_at=CURRENT_TIMESTAMP WHERE id=?", paused);
        JsonNode stale = listing("상품", null, "LATEST", "");
        assertThat(stale.path("items")).isEmpty();
    }

    private static List<Long> ids(JsonNode items) {
        List<Long> ids = new ArrayList<>();
        items.forEach(item -> ids.add(item.path("productId").asLong()));
        return ids;
    }

    private MockHttpServletRequestBuilder categoryListing(String category, String cursor) {
        MockHttpServletRequestBuilder request =
                get("/v1/products")
                        .param("q", "니트")
                        .param("status", "ON_SALE")
                        .param("sort", "PRICE_ASC")
                        .param("cursor", cursor)
                        .param("size", "2");
        return category == null ? request : request.param("category", category);
    }

    private String page(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    private JsonNode priced(String q, String min, String max, String sort, String cursor)
            throws Exception {
        var request =
                get("/v1/products")
                        .param("q", q)
                        .param("sort", sort)
                        .param("cursor", cursor == null ? "" : cursor)
                        .param("size", "2");
        if (min != null) request.param("minPrice", min);
        if (max != null) request.param("maxPrice", max);
        return mapper.readTree(
                        mvc.perform(request)
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString())
                .path("data");
    }

    private JsonNode listing(String q, String state, String sort, String cursor) throws Exception {
        return mapper.readTree(
                        mvc.perform(
                                        get("/v1/products")
                                                .param("q", q)
                                                .param("status", state == null ? "" : state)
                                                .param("sort", sort)
                                                .param("cursor", cursor)
                                                .param("size", "2"))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString())
                .path("data");
    }

    private void benefit(long id, String brand, long originalPrice, String deliveryType) {
        jdbc.update(
                "UPDATE product SET brand_name=?, original_price=?, delivery_type=? WHERE id=?",
                brand,
                originalPrice,
                deliveryType,
                id);
    }

    private MockHttpServletRequestBuilder filteredRequest(
            Map<String, String> filters, String cursor) {
        MockHttpServletRequestBuilder request =
                get("/v1/products").param("q", "니트").param("cursor", cursor).param("size", "2");
        filters.forEach(request::param);
        return request;
    }

    private JsonNode filtered(Map<String, String> filters, String cursor) throws Exception {
        return mapper.readTree(page(filteredRequest(filters, cursor))).path("data");
    }

    private List<Long> allIds(Map<String, String> filters) throws Exception {
        List<Long> ids = new ArrayList<>();
        String cursor = "";
        do {
            JsonNode data = filtered(filters, cursor);
            ids.addAll(ids(data.path("items")));
            cursor = data.path("hasNext").asBoolean() ? data.path("nextCursor").asText() : null;
        } while (cursor != null);
        return ids;
    }

    private long product(String name, long price, SalesStatus status, String sellerId) {
        return product(name, price, status, sellerId, null);
    }

    private long product(
            String name,
            long price,
            SalesStatus status,
            String sellerId,
            ProductCategory category) {
        long id = jdbc.queryForObject("SELECT nextval('product_id_seq')", Long.class);
        String publicationStatus =
                status == null
                        ? "PREPARING"
                        : status == SalesStatus.ON_SALE ? "PUBLIC" : status.name();
        jdbc.update(
                """
                INSERT INTO product (id, seller_id, registration_key, name, description, image_key, category,
                                     publication_status, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, '설명', ?, ?, ?, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """,
                id,
                sellerId,
                "key-" + id,
                name,
                "image-" + id + ".png",
                category == null ? null : category.name(),
                publicationStatus);
        sku(id, price, status == SalesStatus.SOLD_OUT ? 0 : 1);
        return id;
    }

    private void sku(long productId, long price, int available) {
        jdbc.update(
                "INSERT INTO display_sku (product_id, unit_price, available, core_synced) VALUES (?, ?, ?, TRUE)",
                productId,
                price,
                available);
    }

    /** 이전 Core 상품과 판매정보 사본. */
    private long replica(String name) {
        long id =
                products.saveAndFlush(
                                com.shoppinglive.catalog.product.support.ProductReplicaFixtures
                                        .product(name, name, 100L, JwtTestTokens.SELLER))
                        .getId();
        sales.insertIfAbsent(new SalesInfo(id, id * 10, 100, SalesStatus.ON_SALE, 1));
        return id;
    }
}
