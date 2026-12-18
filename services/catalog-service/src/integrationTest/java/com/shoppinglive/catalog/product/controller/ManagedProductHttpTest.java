package com.shoppinglive.catalog.product.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.shoppinglive.catalog.product.service.CoreSkuSync;
import com.shoppinglive.catalog.product.service.SkuChangeService;
import com.shoppinglive.catalog.security.CatalogSecuritySupport;
import com.shoppinglive.common.security.test.JwtTestTokens;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 상품 등록·수정·삭제부터 Core의 일괄 조회까지 HTTP로 확인한다. Core는 요청을 기록하는 로컬 HTTP 서버로 대신한다. */
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:catalog_managed_product;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;LOCK_TIMEOUT=10000",
            "catalog.core-sku-sync.initial-delay=1h"
        })
@AutoConfigureMockMvc
class ManagedProductHttpTest extends CatalogSecuritySupport {
    private static final byte[] WHITE = png(0xFFFFFF);
    private static final byte[] BLACK = png(0x000000);
    private static final CoreStub CORE = new CoreStub();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired CoreSkuSync coreSkuSync;
    @Autowired SkuChangeService skuChanges;

    @DynamicPropertySource
    static void core(DynamicPropertyRegistry properties) {
        properties.add("catalog.sales-client.base-url", CORE::url);
    }

    @BeforeEach
    void coreAccepts() {
        CORE.reset();
    }

    @AfterEach
    void clean() {
        for (String table :
                List.of(
                        "index_task",
                        "sku_option_value",
                        "product_option_value",
                        "product_option",
                        "display_sku",
                        "product_display_history",
                        "product")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    @Test
    @DisplayName("상품을 수정해도 버전 1의 이름과 사진을 조회하고 옵션은 현재 표기로 받는다")
    void keepsFirstVersionAfterUpdate() throws Exception {
        JsonNode created = registered("key-1", shirt("반팔 티셔츠"), WHITE);
        long productId = created.path("productId").asLong();
        long skuId = created.path("skus").path(0).path("skuId").asLong();
        assertThat(created.path("version").asInt()).isEqualTo(1);
        assertThat(created.path("status").asText()).isEqualTo("ON_SALE");

        update(productId, "{\"version\":1,\"name\":\"긴팔 티셔츠\"}", BLACK)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2));

        // 주문 목록은 수정 전후에 산 같은 SKU를 한 번에 조회한다.
        JsonNode found =
                displays(
                        item(skuId, productId, 2),
                        item(skuId, productId, 1),
                        item(skuId, productId, 3));
        assertThat(found.findValuesAsText("version")).containsExactlyInAnyOrder("1", "2");
        assertThat(found.findValuesAsText("skuId")).containsOnly("" + skuId);
        JsonNode first = version(found, 1);
        JsonNode second = version(found, 2);
        assertThat(first.path("name").asText()).isEqualTo("반팔 티셔츠");
        assertThat(first.path("imageUrl")).isEqualTo(created.path("mainImageUrl"));
        assertThat(first.path("options").toString())
                .isEqualTo(
                        "[{\"type\":\"COLOR\",\"value\":\"흰색\"},{\"type\":\"SIZE\",\"value\":\"M\"}]");
        assertThat(second.path("name").asText()).isEqualTo("긴팔 티셔츠");
        assertThat(second.path("options")).isEqualTo(first.path("options"));
        assertThat(image(first)).isEqualTo(WHITE);
        assertThat(image(second)).isEqualTo(BLACK);
    }

    @Test
    @DisplayName("카테고리만 바꾸거나 같은 내용을 보내면 버전과 이력이 늘지 않는다")
    void keepsVersionWhenDisplayIsUnchanged() throws Exception {
        long productId = registered("key-1", shirt("티셔츠"), WHITE).path("productId").asLong();

        update(productId, "{\"version\":1,\"category\":\"FASHION\"}", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.category").value("FASHION"));
        update(productId, "{\"version\":1,\"name\":\" 티셔츠 \",\"description\":\"면 100%\"}", WHITE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1));

        assertThat(historyVersions(productId)).containsExactly(1);
    }

    @Test
    @DisplayName("이력을 저장하지 못하면 상품 수정도 취소한다")
    void rollsBackUpdateWhenHistoryFails() throws Exception {
        long productId = registered("key-1", shirt("티셔츠"), WHITE).path("productId").asLong();
        jdbc.update(
                "INSERT INTO product_display_history VALUES (?, 2, '먼저 있던 이력', '설명', 'key')",
                productId);

        assertThat(
                        update(productId, "{\"version\":1,\"name\":\"새 이름\"}", null)
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isGreaterThanOrEqualTo(400);

        Map<String, Object> product =
                jdbc.queryForMap("SELECT name, version FROM product WHERE id = ?", productId);
        assertThat(product.get("name")).isEqualTo("티셔츠");
        assertThat(((Number) product.get("version")).intValue()).isEqualTo(1);
    }

    @Test
    @DisplayName("여러 요청이 같은 상품을 동시에 수정해도 버전이 겹치거나 이력이 빠지지 않는다")
    void keepsHistoryCompleteUnderConcurrentUpdates() throws Exception {
        long productId = registered("key-1", shirt("티셔츠"), WHITE).path("productId").asLong();

        for (int version = 1; version <= 5; version++) {
            int current = version;
            List<Integer> statuses =
                    concurrently(
                            8,
                            n ->
                                    update(
                                                    productId,
                                                    "{\"version\":%d,\"name\":\"이름 %d-%d\"}"
                                                            .formatted(current, current, n),
                                                    null)
                                            .andReturn()
                                            .getResponse()
                                            .getStatus());
            assertThat(statuses).containsOnlyOnce(200);
            assertThat(Collections.frequency(statuses, 409)).isEqualTo(7);
        }

        assertThat(historyVersions(productId)).containsExactly(1, 2, 3, 4, 5, 6);
        assertThat(
                        jdbc.queryForObject(
                                """
                                SELECT COUNT(*) FROM product p JOIN product_display_history h
                                  ON h.product_id = p.id AND h.product_version = p.version AND h.name = p.name
                                WHERE p.id = ?
                                """,
                                Integer.class,
                                productId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("같은 등록을 다시 보내거나 동시에 보내도 상품과 SKU는 하나다")
    void registersOnceForSameKey() throws Exception {
        List<Long> ids =
                concurrently(
                        6, n -> registered("same", shirt("티셔츠"), WHITE).path("productId").asLong());
        JsonNode again = registered("same", shirt("다른 이름"), BLACK);

        assertThat(Set.copyOf(ids)).containsExactly(again.path("productId").asLong());
        assertThat(again.path("name").asText()).isEqualTo("티셔츠");
        assertThat(count("product")).isEqualTo(1);
        assertThat(count("display_sku")).isEqualTo(1);
        assertThat(count("product_display_history")).isEqualTo(1);
        assertThat(CORE.registeredSkus()).hasSize(1);
    }

    @Test
    @DisplayName("Core에 상품·판매자·가격·재고를 서비스 토큰과 함께 등록한다")
    void registersSkuInCore() throws Exception {
        JsonNode created = registered("key-1", shirt("티셔츠"), WHITE);

        assertThat(CORE.requests).hasSize(1);
        CoreStub.Request request = CORE.requests.getFirst();
        assertThat(request.path())
                .isEqualTo("PUT /v1/internal/skus/" + created.at("/skus/0/skuId").asLong());
        assertThat(request.token()).isEqualTo("test-shopping-commerce-credential-00000001");
        assertThat(mapper.readTree(request.body()))
                .isEqualTo(
                        mapper.readTree(
                                "{\"productId\":%d,\"sellerId\":\"%s\",\"price\":19000,\"available\":5}"
                                        .formatted(
                                                created.path("productId").asLong(),
                                                JwtTestTokens.SELLER)));
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 409, 500})
    @DisplayName("Core가 실패해도 등록은 남고 다음 동기화에서 이어서 처리한다")
    void retriesCoreRegistration(int failure) throws Exception {
        CORE.status = failure;
        JsonNode created = registered("key-1", shirt("티셔츠"), WHITE);
        assertThat(created.path("status").asText()).isEqualTo("READY");

        CORE.status = 204;
        coreSkuSync.syncAll();

        assertThat(registered("key-1", shirt("티셔츠"), WHITE).path("status").asText())
                .isEqualTo("ON_SALE");
        assertThat(CORE.registeredSkus()).hasSize(1);
        int before = CORE.requests.size();
        coreSkuSync.syncAll();
        assertThat(CORE.requests).hasSize(before);
    }

    @Test
    @DisplayName("삭제하면 Core에서 판매를 끝내고 이전 버전의 이름과 사진은 계속 조회한다")
    void keepsHistoryAfterDelete() throws Exception {
        JsonNode created = registered("key-1", shirt("티셔츠"), WHITE);
        long productId = created.path("productId").asLong();
        long skuId = created.at("/skus/0/skuId").asLong();

        remove(productId, 1, sellerBearer()).andExpect(status().isNoContent());
        remove(productId, 1, sellerBearer()).andExpect(status().isNoContent());
        update(productId, "{\"version\":1,\"name\":\"수정\"}", null).andExpect(status().isNotFound());

        assertThat(CORE.requests.getLast().path())
                .isEqualTo("PUT /v1/internal/skus/" + skuId + "/sale-end");
        JsonNode display = displays(item(skuId, productId, 1)).path(0);
        assertThat(display.path("name").asText()).isEqualTo("티셔츠");
        assertThat(image(display)).isEqualTo(WHITE);
        assertThat(display.path("orderable")).isEqualTo(BooleanNode.FALSE);
    }

    @ParameterizedTest
    @CsvSource({"PUBLIC,true", "SOLD_OUT,true", "PRIVATE,false", "PREPARING,false"})
    @DisplayName("주문 가능 여부는 어느 버전을 조회해도 상품의 현재 상태를 따른다")
    void reportsOrderableByCurrentStatus(String status, boolean orderable) throws Exception {
        JsonNode created = registered("key-1", shirt("반팔"), WHITE);
        long productId = created.path("productId").asLong();
        long skuId = created.at("/skus/0/skuId").asLong();
        update(productId, "{\"version\":1,\"name\":\"긴팔\"}", null).andExpect(status().isOk());
        // 숨기는 API가 아직 없어 상태를 직접 바꾼다.
        jdbc.update("UPDATE product SET publication_status = ? WHERE id = ?", status, productId);

        JsonNode found = displays(item(skuId, productId, 1), item(skuId, productId, 2));

        assertThat(version(found, 1).path("name").asText()).isEqualTo("반팔");
        assertThat(version(found, 2).path("name").asText()).isEqualTo("긴팔");
        assertThat(found.findValues("orderable"))
                .containsExactly(BooleanNode.valueOf(orderable), BooleanNode.valueOf(orderable));
    }

    @Test
    @DisplayName("등록 중인 상품은 주문할 수 없고 Core 등록을 마치면 품절이어도 주문 가능으로 바뀐다")
    void becomesOrderableAfterCoreRegistration() throws Exception {
        CORE.status = 500;
        JsonNode created = registered("key-1", plain("바지"), WHITE);
        String item =
                item(created.at("/skus/0/skuId").asLong(), created.path("productId").asLong(), 1);
        assertThat(displays(item).path(0).path("orderable")).isEqualTo(BooleanNode.FALSE);

        CORE.status = 204;
        coreSkuSync.syncAll();

        assertThat(displays(item).path(0).path("orderable")).isEqualTo(BooleanNode.TRUE);
    }

    @Test
    @DisplayName("Core에 등록하기 전에 삭제한 상품도 등록한 다음 판매를 끝낸다")
    void endsSaleOfProductDeletedBeforeRegistration() throws Exception {
        CORE.status = 500;
        JsonNode created = registered("key-1", shirt("티셔츠"), WHITE);
        remove(created.path("productId").asLong(), 1, sellerBearer())
                .andExpect(status().isNoContent());
        CORE.reset();

        coreSkuSync.syncAll();

        String sku = "PUT /v1/internal/skus/" + created.at("/skus/0/skuId").asLong();
        assertThat(CORE.requests.stream().map(CoreStub.Request::path))
                .containsExactly(sku, sku + "/sale-end");
    }

    @Test
    @DisplayName("공개 상세는 주문에 필요한 현재 버전과 옵션별 SKU를 반환한다")
    void returnsVersionAndSkusInPublicDetail() throws Exception {
        JsonNode created =
                registered(
                        "key-1",
                        """
                        {"name":"티셔츠","description":"면","skus":[
                         {"price":15000,"initialStock":0,"options":[{"type":"COLOR","value":"흰색"}]},
                         {"price":21000,"initialStock":2,"options":[{"type":"COLOR","value":"검정"}]},
                         {"price":19000,"initialStock":3,"options":[{"type":"COLOR","value":"빨강"}]}]}
                        """,
                        WHITE);
        long productId = created.path("productId").asLong();
        long firstSku = created.at("/skus/0/skuId").asLong();
        update(productId, "{\"version\":1,\"name\":\"긴팔\"}", BLACK).andExpect(status().isOk());

        JsonNode detail = detail(productId);

        assertThat(detail.path("version").asInt()).isEqualTo(2);
        assertThat(detail.path("skus"))
                .isEqualTo(
                        mapper.readTree(
                                """
                                [{"skuId":%d,"options":[{"type":"COLOR","value":"흰색"}],"price":15000,"available":0},
                                 {"skuId":%d,"options":[{"type":"COLOR","value":"검정"}],"price":21000,"available":2},
                                 {"skuId":%d,"options":[{"type":"COLOR","value":"빨강"}],"price":19000,"available":3}]
                                """
                                        .formatted(firstSku, firstSku + 1, firstSku + 2)));
        assertThat(detail.path("price").asLong()).isEqualTo(19000);
        assertThat(detail.path("available").asInt()).isEqualTo(5);
        assertThat(detail.path("salesStatus").asText()).isEqualTo("ON_SALE");
        assertThat(detail.path("purchasable").asBoolean()).isTrue();
        // 상세에서 본 버전으로 조회하면 같은 이름과 사진이 나온다.
        JsonNode ordered =
                displays(item(firstSku, productId, detail.path("version").asInt())).path(0);
        assertThat(ordered.path("name")).isEqualTo(detail.path("name"));
        assertThat(ordered.path("imageUrl")).isEqualTo(detail.path("mainImageUrl"));
    }

    @Test
    @DisplayName("등록·수정한 브랜드명·정가·배송 유형은 상세와 내부 표시에 나오고 넣지 않으면 null이다")
    void returnsBrandOriginalPriceAndDeliveryType() throws Exception {
        JsonNode bare = registered("key-0", plain("기본"), WHITE);
        assertThat(detail(bare.path("productId").asLong()).path("brandName").isNull()).isTrue();
        assertThat(
                        currentDisplays(bare.at("/skus/0/skuId").asLong())
                                .path(0)
                                .path("originalPrice")
                                .isNull())
                .isTrue();

        JsonNode created =
                registered(
                        "key-1",
                        """
                        {"name":"티셔츠","description":"면","brandName":" 나이키 ","originalPrice":30000,"deliveryType":"TODAY",
                         "skus":[{"price":19000,"initialStock":5}]}
                        """,
                        WHITE);
        long productId = created.path("productId").asLong();
        long sku = created.at("/skus/0/skuId").asLong();
        JsonNode detail = detail(productId);
        assertThat(detail.path("brandName").asText()).isEqualTo("나이키");
        assertThat(detail.path("originalPrice").asLong()).isEqualTo(30000);
        assertThat(detail.path("deliveryType").asText()).isEqualTo("TODAY");
        JsonNode display = currentDisplays(sku).path(0);
        assertThat(display.path("brandName").asText()).isEqualTo("나이키");
        assertThat(display.path("originalPrice").asLong()).isEqualTo(30000);

        update(
                        productId,
                        "{\"version\":1,\"brandName\":\"아디다스\",\"originalPrice\":25000,\"deliveryType\":\"DAWN\"}",
                        null)
                .andExpect(status().isOk());
        detail = detail(productId);
        assertThat(detail.path("version").asInt()).isEqualTo(1);
        assertThat(detail.path("brandName").asText()).isEqualTo("아디다스");
        assertThat(detail.path("originalPrice").asLong()).isEqualTo(25000);
        assertThat(detail.path("deliveryType").asText()).isEqualTo("DAWN");

        register(
                        "key-2",
                        "{\"name\":\"a\",\"description\":\"b\",\"originalPrice\":-1,\"skus\":[{\"price\":1000,\"initialStock\":0}]}",
                        WHITE,
                        sellerBearer())
                .andExpect(status().isBadRequest());
        register(
                        "key-3",
                        "{\"name\":\"a\",\"description\":\"b\",\"brandName\":\"%s\",\"skus\":[{\"price\":1000,\"initialStock\":0}]}"
                                .formatted("가".repeat(81)),
                        WHITE,
                        sellerBearer())
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("옵션이 없는 상품도 상세에 SKU 하나를 반환하고 품절이면 품절로 표시한다")
    void returnsSingleSkuWithoutOptions() throws Exception {
        JsonNode created = registered("key-1", plain("바지"), WHITE);

        JsonNode detail = detail(created.path("productId").asLong());

        assertThat(detail.path("skus"))
                .isEqualTo(
                        mapper.readTree(
                                "[{\"skuId\":%d,\"options\":[],\"price\":1000,\"available\":0}]"
                                        .formatted(created.at("/skus/0/skuId").asLong())));
        assertThat(detail.path("salesStatus").asText()).isEqualTo("SOLD_OUT");
        assertThat(detail.path("price").asLong()).isEqualTo(1000);
        mvc.perform(
                        get(
                                "/v1/products/"
                                        + created.path("productId").asLong()
                                        + "/purchase-check?quantity=1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unitPrice").value(1000));
    }

    @Test
    @DisplayName("등록 중이거나 숨기거나 삭제한 상품의 상세는 404다")
    void hidesUnavailableProductsFromDetail() throws Exception {
        CORE.status = 500;
        long preparing = registered("key-1", shirt("등록 중"), WHITE).path("productId").asLong();
        CORE.status = 204;
        long hidden = registered("key-2", shirt("숨김"), WHITE).path("productId").asLong();
        jdbc.update("UPDATE product SET publication_status = 'PRIVATE' WHERE id = ?", hidden);
        long deleted = registered("key-3", shirt("삭제"), WHITE).path("productId").asLong();
        remove(deleted, 1, sellerBearer()).andExpect(status().isNoContent());

        for (long productId : List.of(preparing, hidden, deleted)) {
            mvc.perform(get("/v1/products/" + productId)).andExpect(status().isNotFound());
        }
    }

    @Test
    @DisplayName("수정하는 동안 조회해도 이름·사진·버전이 섞이지 않는다")
    void readsNameImageAndVersionTogether() throws Exception {
        JsonNode created = registered("key-1", shirt("이름 1"), WHITE);
        long productId = created.path("productId").asLong();
        String white = created.path("mainImageUrl").asText();

        try (var executor = Executors.newSingleThreadExecutor()) {
            Future<?> updates =
                    executor.submit(
                            () -> {
                                for (int v = 1; v <= 30; v++) {
                                    update(
                                                    productId,
                                                    "{\"version\":%d,\"name\":\"이름 %d\"}"
                                                            .formatted(v, v + 1),
                                                    v % 2 == 1 ? BLACK : WHITE)
                                            .andExpect(status().isOk());
                                }
                                return null;
                            });
            do {
                JsonNode current = currentDisplays(created.at("/skus/0/skuId").asLong()).path(0);
                int currentVersion = current.path("version").asInt();
                assertThat(current.path("name").asText()).isEqualTo("이름 " + currentVersion);
                assertThat(current.path("imageUrl").asText().equals(white))
                        .isEqualTo(currentVersion % 2 == 1);
                JsonNode detail = detail(productId);
                int version = detail.path("version").asInt();
                assertThat(detail.path("name").asText()).isEqualTo("이름 " + version);
                assertThat(detail.path("mainImageUrl").asText().equals(white))
                        .isEqualTo(version % 2 == 1);
            } while (!updates.isDone());
            updates.get();
        }
        assertThat(detail(productId).path("version").asInt()).isEqualTo(31);
    }

    @Test
    @DisplayName("없는 버전과 상품에 속하지 않는 SKU는 빼고 200으로 응답한다")
    void omitsUnknownVersions() throws Exception {
        JsonNode shirt = registered("key-1", shirt("티셔츠"), WHITE);
        JsonNode pants = registered("key-2", plain("바지"), BLACK);
        long shirtId = shirt.path("productId").asLong();
        long pantsId = pants.path("productId").asLong();
        long shirtSku = shirt.at("/skus/0/skuId").asLong();
        long pantsSku = pants.at("/skus/0/skuId").asLong();

        assertThat(displays(item(shirtSku, shirtId, 2))).isEmpty();
        assertThat(displays(item(shirtSku, pantsId, 1))).isEmpty();
        assertThat(displays(item(999_999_999L, shirtId, 1))).isEmpty();
        assertThat(displays()).isEmpty();
        JsonNode found =
                displays(
                        item(shirtSku, shirtId, 1),
                        item(pantsSku, pantsId, 1),
                        item(999_999_999L, shirtId, 1));
        assertThat(found.findValuesAsText("skuId"))
                .containsExactlyInAnyOrder("" + shirtSku, "" + pantsSku);
        assertThat(found.findValues("options").stream().map(JsonNode::size))
                .containsExactlyInAnyOrder(2, 0);
    }

    @Test
    @DisplayName("SKU ID만으로 현재 버전의 이름·사진·옵션을 조회하고 없는 SKU는 뺀다")
    void findsCurrentDisplaysBySku() throws Exception {
        JsonNode shirt = registered("key-1", shirt("반팔"), WHITE);
        JsonNode pants = registered("key-2", plain("바지"), BLACK);
        long shirtId = shirt.path("productId").asLong();
        long shirtSku = shirt.at("/skus/0/skuId").asLong();
        long pantsSku = pants.at("/skus/0/skuId").asLong();
        update(shirtId, "{\"version\":1,\"name\":\"긴팔\"}", BLACK).andExpect(status().isOk());

        JsonNode found = currentDisplays(999_999_999L, shirtSku, pantsSku);

        assertThat(found).hasSize(2);
        JsonNode current = sku(found, shirtSku);
        assertThat(current.path("version").asInt()).isEqualTo(2);
        assertThat(current.path("name").asText()).isEqualTo("긴팔");
        assertThat(image(current)).isEqualTo(BLACK);
        // 받은 버전으로 주문 품목을 조회하면 같은 내용이 나온다.
        assertThat(current).isEqualTo(displays(item(shirtSku, shirtId, 2)).path(0));
        assertThat(sku(found, pantsSku).path("version").asInt()).isEqualTo(1);
        assertThat(sku(found, pantsSku).path("options")).isEmpty();
        assertThat(currentDisplays(999_999_999L)).isEmpty();
    }

    @Test
    @DisplayName("현재 정보 조회는 숨기거나 삭제한 상품도 이름과 함께 주문 불가로 반환한다")
    void returnsUnavailableProductsAsNotOrderable() throws Exception {
        JsonNode onSale = registered("key-1", shirt("판매 중"), WHITE);
        JsonNode hidden = registered("key-2", shirt("숨김"), WHITE);
        JsonNode deleted = registered("key-3", shirt("삭제"), WHITE);
        jdbc.update(
                "UPDATE product SET publication_status = 'PRIVATE' WHERE id = ?",
                hidden.path("productId").asLong());
        remove(deleted.path("productId").asLong(), 1, sellerBearer())
                .andExpect(status().isNoContent());

        JsonNode found =
                currentDisplays(
                        onSale.at("/skus/0/skuId").asLong(),
                        hidden.at("/skus/0/skuId").asLong(),
                        deleted.at("/skus/0/skuId").asLong());

        Map<String, Boolean> orderable = new HashMap<>();
        for (JsonNode display : found) {
            orderable.put(display.path("name").asText(), display.path("orderable").booleanValue());
        }
        assertThat(orderable).isEqualTo(Map.of("판매 중", true, "숨김", false, "삭제", false));
    }

    @Test
    @DisplayName("현재 정보 조회는 서로 다른 양수 SKU ID 1~100개와 Core의 서비스 토큰만 받는다")
    void validatesCurrentDisplayRequest() throws Exception {
        currentDisplays(LongStream.rangeClosed(1, 100).toArray());
        for (String body :
                List.of(
                        "{}",
                        "{\"skuIds\":[]}",
                        "{\"skuIds\":[1,1]}",
                        "{\"skuIds\":[0]}",
                        "{\"skuIds\":[null]}",
                        "{\"skuIds\":"
                                + Arrays.toString(LongStream.rangeClosed(1, 101).toArray())
                                + "}")) {
            findCurrent(body, COMMERCECORE_KEY).andExpect(status().isBadRequest());
        }
        findCurrent("{\"skuIds\":[1]}", null).andExpect(status().isUnauthorized());
        findCurrent("{\"skuIds\":[1]}", "wrong-token-000000000000000000000000000001")
                .andExpect(status().isUnauthorized());
        findCurrent("{\"skuIds\":[1]}", LIVE_KEY).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("DB 조회에 실패하면 빈 목록이 아니라 5xx로 응답한다")
    void reportsQueryFailureAsServerError() throws Exception {
        jdbc.execute("ALTER TABLE product_display_history RENAME TO product_display_history_moved");
        try {
            assertThat(
                            find("{\"items\":[" + item(1, 1, 1) + "]}", COMMERCECORE_KEY)
                                    .andReturn()
                                    .getResponse()
                                    .getStatus())
                    .isGreaterThanOrEqualTo(500);
        } finally {
            jdbc.execute(
                    "ALTER TABLE product_display_history_moved RENAME TO product_display_history");
        }
        jdbc.execute("ALTER TABLE display_sku RENAME TO display_sku_moved");
        try {
            assertThat(
                            findCurrent("{\"skuIds\":[1]}", COMMERCECORE_KEY)
                                    .andReturn()
                                    .getResponse()
                                    .getStatus())
                    .isGreaterThanOrEqualTo(500);
        } finally {
            jdbc.execute("ALTER TABLE display_sku_moved RENAME TO display_sku");
        }
    }

    @Test
    @DisplayName("조회 요청은 100개까지 받고 같은 항목의 중복이나 잘못된 버전은 400으로 거절한다")
    void validatesDisplayRequest() throws Exception {
        displays(hundredItems(100));
        for (String items :
                List.of(
                        String.join(",", hundredItems(101)),
                        item(1, 1, 1) + "," + item(1, 1, 1),
                        item(1, 1, 0),
                        "{\"skuId\":1,\"productId\":1}",
                        "null")) {
            find("{\"items\":[" + items + "]}", COMMERCECORE_KEY)
                    .andExpect(status().isBadRequest());
        }
        find("{}", COMMERCECORE_KEY).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("일괄 조회는 Core의 서비스 토큰만 허용한다")
    void requiresCoreToken() throws Exception {
        find("{\"items\":[]}", null).andExpect(status().isUnauthorized());
        find("{\"items\":[]}", "wrong-token-000000000000000000000000000001")
                .andExpect(status().isUnauthorized());
        find("{\"items\":[]}", LIVE_KEY).andExpect(status().isForbidden());
        mvc.perform(
                        post("/v1/internal/product-displays")
                                .header("Authorization", sellerBearer())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"items\":[]}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("판매자는 본인 상품만 최근 등록한 순서로 SKU와 함께 조회하고 삭제한 상품은 보지 않는다")
    void listsOwnProducts() throws Exception {
        JsonNode shirt =
                registered(
                        "key-1",
                        """
                        {"name":"티셔츠","description":"면","skus":[
                         {"price":15000,"initialStock":1,"options":[{"type":"COLOR","value":"흰색"},{"type":"SIZE","value":"M"}]},
                         {"price":21000,"initialStock":2,"options":[{"type":"COLOR","value":"검정"},{"type":"SIZE","value":"L"}]}]}
                        """,
                        WHITE);
        JsonNode deleted = registered("key-2", shirt("삭제할 상품"), WHITE);
        JsonNode soldOut = registered("key-3", plain("품절 바지"), BLACK);
        String otherSeller =
                "Bearer " + TOKENS.token(JwtTestTokens.MEMBER_A, Set.of("USER", "SELLER"));
        JsonNode others =
                data(
                        register("key-1", shirt("다른 판매자 상품"), WHITE, otherSeller)
                                .andExpect(status().isCreated())
                                .andReturn()
                                .getResponse());
        legacyProduct(7, "이전 Core 상품");
        remove(deleted.path("productId").asLong(), 1, sellerBearer())
                .andExpect(status().isNoContent());

        JsonNode page = sellerProducts("", sellerBearer());

        // 등록 응답과 형식이 같고 옵션이 없는 상품도 SKU 하나가 있다.
        assertThat(page.path("items")).containsExactly(soldOut, shirt);
        assertThat(soldOut.path("status").asText()).isEqualTo("SOLD_OUT");
        assertThat(soldOut.at("/skus/0/options").isEmpty()).isTrue();
        assertThat(shirt.path("skus")).hasSize(2);
        assertThat(page.path("totalElements").asLong()).isEqualTo(2);
        assertThat(sellerProducts("", otherSeller).path("items")).containsExactly(others);

        long productId = shirt.path("productId").asLong();
        update(productId, "{\"version\":1,\"name\":\"긴팔\"}", null).andExpect(status().isOk());
        JsonNode updated = sellerProducts("", sellerBearer()).at("/items/1");
        assertThat(updated.path("name").asText()).isEqualTo("긴팔");
        assertThat(updated.path("version").asInt()).isEqualTo(2);
    }

    @Test
    @DisplayName("본인 상품 목록을 페이지로 나누고 범위를 벗어난 값은 400으로 거절한다")
    void pagesOwnProducts() throws Exception {
        for (int n = 1; n <= 3; n++) registered("key-" + n, shirt("상품 " + n), WHITE);

        JsonNode first = sellerProducts("?size=2", sellerBearer());
        JsonNode second = sellerProducts("?page=1&size=2", sellerBearer());
        JsonNode last = sellerProducts("?page=2147483647&size=100", sellerBearer());

        assertThat(first.path("items").findValuesAsText("name")).containsExactly("상품 3", "상품 2");
        assertThat(second.path("items").findValuesAsText("name")).containsExactly("상품 1");
        assertThat(second.path("page").asInt()).isEqualTo(1);
        assertThat(second.path("size").asInt()).isEqualTo(2);
        assertThat(second.path("totalElements").asLong()).isEqualTo(3);
        assertThat(last.path("items").isEmpty()).isTrue();
        assertThat(last.path("totalElements").asLong()).isEqualTo(3);
        assertThat(sellerProducts("", sellerBearer()).path("size").asInt()).isEqualTo(20);
        for (String query : List.of("?page=-1", "?size=0", "?size=101", "?page=a")) {
            listSellerProducts(query, sellerBearer()).andExpect(status().isBadRequest());
        }
    }

    @Test
    @DisplayName("본인 상품 목록은 판매자만 조회한다")
    void requiresSellerForList() throws Exception {
        mvc.perform(get("/v1/seller/products")).andExpect(status().isUnauthorized());
        listSellerProducts("", userBearer()).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("가격을 바꾸면 Core에 전달하고 상세와 본인 상품 목록에도 새 가격이 보인다")
    void changesPrice() throws Exception {
        JsonNode created = registered("key-1", shirt("티셔츠"), WHITE);
        long productId = created.path("productId").asLong();
        long skuId = created.at("/skus/0/skuId").asLong();

        changePrice(productId, skuId, "{\"price\":12000}", sellerBearer())
                .andExpect(status().isNoContent());

        CoreStub.Request request = CORE.requests.getLast();
        assertThat(request.path()).isEqualTo("PUT /v1/internal/skus/" + skuId + "/price");
        assertThat(mapper.readTree(request.body()))
                .isEqualTo(
                        mapper.readTree(
                                "{\"sellerId\":\"%s\",\"price\":12000}"
                                        .formatted(JwtTestTokens.SELLER)));
        JsonNode detail = detail(productId);
        assertThat(detail.path("price").asLong()).isEqualTo(12000);
        assertThat(detail.at("/skus/0/price").asLong()).isEqualTo(12000);
        assertThat(detail.path("version").asInt()).isEqualTo(1);
        assertThat(sellerProducts("", sellerBearer()).at("/items/0/skus/0/price").asLong())
                .isEqualTo(12000);
    }

    @Test
    @DisplayName("Core만 바뀌고 Catalog 저장이 실패하면 같은 가격으로 다시 보내 맞춘다")
    void repairsPriceByRetry() throws Exception {
        JsonNode created = registered("key-1", shirt("티셔츠"), WHITE);
        long productId = created.path("productId").asLong();
        long skuId = created.at("/skus/0/skuId").asLong();
        jdbc.execute(
                "ALTER TABLE display_sku ADD CONSTRAINT reject_price CHECK (unit_price <> 12000)");
        try {
            changePrice(productId, skuId, "{\"price\":12000}", sellerBearer())
                    .andExpect(status().isInternalServerError());
        } finally {
            jdbc.execute("ALTER TABLE display_sku DROP CONSTRAINT reject_price");
        }
        assertThat(CORE.requests.getLast().path()).endsWith("/price");
        assertThat(detail(productId).path("price").asLong()).isEqualTo(19000);

        changePrice(productId, skuId, "{\"price\":12000}", sellerBearer())
                .andExpect(status().isNoContent());
        assertThat(detail(productId).path("price").asLong()).isEqualTo(12000);
    }

    @Test
    @DisplayName("재고 증감을 Core에 그대로 전달한다")
    void adjustsStock() throws Exception {
        JsonNode created = registered("key-1", shirt("티셔츠"), WHITE);
        long skuId = created.at("/skus/0/skuId").asLong();

        adjustStock(created.path("productId").asLong(), skuId, "{\"quantityDelta\":-3}")
                .andExpect(status().isNoContent());

        CoreStub.Request request = CORE.requests.getLast();
        assertThat(request.path())
                .isEqualTo("POST /v1/internal/skus/" + skuId + "/stock-adjustments");
        assertThat(mapper.readTree(request.body()))
                .isEqualTo(
                        mapper.readTree(
                                "{\"sellerId\":\"%s\",\"quantityDelta\":-3}"
                                        .formatted(JwtTestTokens.SELLER)));
    }

    @ParameterizedTest
    @CsvSource({"400,400", "404,404", "409,409", "401,503", "500,503", "0,503"})
    @DisplayName("Core가 거절하거나 응답하지 않으면 한 번만 보내고 화면의 가격을 바꾸지 않는다")
    void reportsCoreFailureWithoutRetry(int coreStatus, int expected) throws Exception {
        JsonNode created = registered("key-1", shirt("티셔츠"), WHITE);
        long productId = created.path("productId").asLong();
        long skuId = created.at("/skus/0/skuId").asLong();
        CORE.requests.clear();
        CORE.status = coreStatus;

        ResultActions stock = adjustStock(productId, skuId, "{\"quantityDelta\":5}");
        assertThat(CORE.requests).hasSize(1);
        ResultActions price = changePrice(productId, skuId, "{\"price\":12000}", sellerBearer());

        stock.andExpect(status().is(expected));
        price.andExpect(status().is(expected));
        if (expected == 503) {
            assertThat(message(stock)).contains("두 번 적용", "현재 재고를 먼저 확인");
            assertThat(message(price)).contains("같은 가격으로 다시 시도");
        }
        assertThat(detail(productId).path("price").asLong()).isEqualTo(19000);
    }

    @Test
    @DisplayName("본인 상품의 등록을 마친 SKU만 가격과 재고를 바꾸고 나머지는 Core에 보내지 않는다")
    void changesOnlyOwnRegisteredSku() throws Exception {
        JsonNode created = registered("key-1", shirt("티셔츠"), WHITE);
        JsonNode another = registered("key-2", shirt("다른 상품"), WHITE);
        CORE.status = 500;
        JsonNode pending = registered("key-3", shirt("등록 중"), WHITE);
        CORE.reset();
        long productId = created.path("productId").asLong();
        long skuId = created.at("/skus/0/skuId").asLong();
        String price = "{\"price\":12000}";
        String otherSeller =
                "Bearer " + TOKENS.token(JwtTestTokens.MEMBER_A, Set.of("USER", "SELLER"));

        mvc.perform(
                        put("/v1/seller/products/1/skus/1/price")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(price))
                .andExpect(status().isUnauthorized());
        changePrice(productId, skuId, price, userBearer()).andExpect(status().isForbidden());
        changePrice(productId, skuId, price, otherSeller).andExpect(status().isForbidden());
        changePrice(productId, another.at("/skus/0/skuId").asLong(), price, sellerBearer())
                .andExpect(status().isNotFound());
        changePrice(
                        pending.path("productId").asLong(),
                        pending.at("/skus/0/skuId").asLong(),
                        price,
                        sellerBearer())
                .andExpect(status().isConflict());
        for (String body : List.of("{}", "{\"price\":0}", "{\"price\":\"a\"}")) {
            changePrice(productId, skuId, body, sellerBearer()).andExpect(status().isBadRequest());
        }
        adjustStock(productId, skuId, "{}").andExpect(status().isBadRequest());
        adjustStock(productId, another.at("/skus/0/skuId").asLong(), "{\"quantityDelta\":1}")
                .andExpect(status().isNotFound());
        assertThat(CORE.requests).isEmpty();

        remove(productId, 1, sellerBearer()).andExpect(status().isNoContent());
        CORE.requests.clear();
        adjustStock(productId, skuId, "{\"quantityDelta\":1}").andExpect(status().isNotFound());
        assertThat(CORE.requests).isEmpty();
    }

    @Test
    @DisplayName("Core에서 바뀐 가격과 재고가 상세와 본인 상품 목록에 보이고 품절과 재입고를 오간다")
    void reflectsCoreChanges() throws Exception {
        JsonNode created =
                registered(
                        "key-1",
                        """
                        {"name":"티셔츠","description":"면","skus":[
                         {"price":15000,"initialStock":4,"options":[{"type":"COLOR","value":"흰색"}]},
                         {"price":21000,"initialStock":2,"options":[{"type":"COLOR","value":"검정"}]}]}
                        """,
                        WHITE);
        long productId = created.path("productId").asLong();
        long white = created.at("/skus/0/skuId").asLong();
        long black = created.at("/skus/1/skuId").asLong();

        skuChanges.applyPrice(black, 20000);
        skuChanges.applyStock(white, 0);
        JsonNode detail = detail(productId);
        assertThat(detail.path("price").asLong()).isEqualTo(20000);
        assertThat(detail.path("available").asInt()).isEqualTo(2);
        assertThat(detail.path("salesStatus").asText()).isEqualTo("ON_SALE");

        skuChanges.applyStock(black, 0);
        assertThat(detail(productId).path("salesStatus").asText()).isEqualTo("SOLD_OUT");
        skuChanges.applyStock(white, 7);
        detail = detail(productId);
        assertThat(detail.path("salesStatus").asText()).isEqualTo("ON_SALE");
        assertThat(detail.path("price").asLong()).isEqualTo(15000);
        assertThat(detail.path("version").asInt()).isEqualTo(1);
        JsonNode mine = sellerProducts("", sellerBearer()).at("/items/0");
        assertThat(mine.path("status").asText()).isEqualTo("ON_SALE");
        assertThat(mine.at("/skus/0/available").asInt()).isEqualTo(7);
        assertThat(mine.at("/skus/1/price").asLong()).isEqualTo(20000);
    }

    @Test
    @DisplayName("가격이나 품절 여부가 그대로면 검색을 다시 색인하지 않는다")
    void requestsIndexingOnlyWhenSearchChanges() throws Exception {
        long skuId = registered("key-1", shirt("티셔츠"), WHITE).at("/skus/0/skuId").asLong();
        jdbc.update("DELETE FROM index_task");

        skuChanges.applyPrice(skuId, 19000);
        skuChanges.applyStock(skuId, 5);
        skuChanges.applyStock(skuId, 3);
        assertThat(count("index_task")).isZero();

        skuChanges.applyPrice(skuId, 18000);
        assertThat(count("index_task")).isEqualTo(1);
        skuChanges.applyStock(skuId, 0);
        assertThat(count("index_task")).isEqualTo(2);
    }

    @Test
    @DisplayName("등록 중에 이벤트가 먼저 와도 공개하지 않고 등록을 마치면 먼저 받은 값으로 공개한다")
    void keepsPreparingUntilAllSkusAreRegistered() throws Exception {
        CORE.status = 500;
        JsonNode created = registered("key-1", plain("바지"), WHITE);
        long productId = created.path("productId").asLong();
        long skuId = created.at("/skus/0/skuId").asLong();

        skuChanges.applyPrice(skuId, 2000);
        skuChanges.applyStock(skuId, 3);
        mvc.perform(get("/v1/products/" + productId)).andExpect(status().isNotFound());
        assertThat(sellerProducts("", sellerBearer()).at("/items/0/status").asText())
                .isEqualTo("READY");

        CORE.status = 204;
        coreSkuSync.syncAll();
        JsonNode detail = detail(productId);
        assertThat(detail.path("salesStatus").asText()).isEqualTo("ON_SALE");
        assertThat(detail.path("price").asLong()).isEqualTo(2000);
        assertThat(detail.path("available").asInt()).isEqualTo(3);
    }

    @Test
    @DisplayName("모르는 SKU와 삭제한 상품의 이벤트는 아무것도 바꾸지 않고 숨긴 상품은 숨긴 채로 둔다")
    void ignoresUnknownAndDeletedSku() throws Exception {
        JsonNode created = registered("key-1", shirt("삭제"), WHITE);
        long deletedSku = created.at("/skus/0/skuId").asLong();
        remove(created.path("productId").asLong(), 1, sellerBearer())
                .andExpect(status().isNoContent());
        JsonNode hidden = registered("key-2", shirt("숨김"), WHITE);
        long hiddenId = hidden.path("productId").asLong();
        jdbc.update("UPDATE product SET publication_status = 'PRIVATE' WHERE id = ?", hiddenId);
        jdbc.update("DELETE FROM index_task");

        for (long skuId : List.of(deletedSku, Long.MAX_VALUE)) {
            skuChanges.applyPrice(skuId, 100);
            skuChanges.applyStock(skuId, 0);
        }
        assertThat(count("index_task")).isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT unit_price FROM display_sku WHERE sku_id = ?",
                                Long.class,
                                deletedSku))
                .isEqualTo(19000);

        long hiddenSku = hidden.at("/skus/0/skuId").asLong();
        skuChanges.applyStock(hiddenSku, 0);
        skuChanges.applyStock(hiddenSku, 4);
        mvc.perform(get("/v1/products/" + hiddenId)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("한 상품의 여러 SKU가 동시에 품절되어도 상품은 품절로 남는다")
    void recalculatesStatusUnderConcurrentStockChanges() throws Exception {
        JsonNode created =
                registered(
                        "key-1",
                        """
                        {"name":"티셔츠","description":"면","skus":[
                         {"price":1000,"initialStock":1,"options":[{"type":"COLOR","value":"흰색"}]},
                         {"price":1000,"initialStock":1,"options":[{"type":"COLOR","value":"검정"}]},
                         {"price":1000,"initialStock":1,"options":[{"type":"COLOR","value":"빨강"}]}]}
                        """,
                        WHITE);
        long productId = created.path("productId").asLong();
        long firstSku = created.at("/skus/0/skuId").asLong();

        for (int round = 0; round < 10; round++) {
            for (int available : List.of(0, 1)) {
                concurrently(
                        3,
                        n -> {
                            skuChanges.applyStock(firstSku + n, available);
                            return n;
                        });
                assertThat(detail(productId).path("salesStatus").asText())
                        .isEqualTo(available == 0 ? "SOLD_OUT" : "ON_SALE");
            }
        }
    }

    @Test
    @DisplayName("판매자만 본인 상품을 바꿀 수 있다")
    void requiresOwningSeller() throws Exception {
        long productId = registered("key-1", shirt("티셔츠"), WHITE).path("productId").asLong();
        String otherSeller =
                "Bearer " + TOKENS.token(JwtTestTokens.MEMBER_A, Set.of("USER", "SELLER"));

        register("key-2", shirt("티셔츠"), WHITE, userBearer()).andExpect(status().isForbidden());
        remove(productId, 1, userBearer()).andExpect(status().isForbidden());
        remove(productId, 1, otherSeller).andExpect(status().isForbidden());
        mvc.perform(delete("/v1/seller/products/" + productId + "?version=1"))
                .andExpect(status().isUnauthorized());
        remove(productId, 9, sellerBearer()).andExpect(status().isConflict());
        remove(productId + 1, 1, sellerBearer()).andExpect(status().isNotFound());
        // 같은 키라도 판매자가 다르면 다른 등록이다.
        register("key-1", shirt("티셔츠"), WHITE, otherSeller).andExpect(status().isCreated());
        assertThat(count("product")).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "[]",
                "[{\"price\":0,\"initialStock\":1}]",
                "[{\"price\":1000,\"initialStock\":-1}]",
                "[{\"price\":1000,\"initialStock\":1},{\"price\":2000,\"initialStock\":1}]",
                "[{\"price\":1000,\"initialStock\":1,\"options\":[{\"type\":\"COLOR\",\"value\":\" \"}]}]",
                "[{\"price\":1000,\"initialStock\":1,\"options\":[{\"type\":\"COLOR\",\"value\":\"흰색\"},{\"type\":\"COLOR\",\"value\":\"검정\"}]}]",
                "[{\"price\":1000,\"initialStock\":1,\"options\":[{\"type\":\"COLOR\",\"value\":\"흰색\"}]},{\"price\":1000,\"initialStock\":1,\"options\":[{\"type\":\"SIZE\",\"value\":\"M\"}]}]",
                "[{\"price\":1000,\"initialStock\":1,\"options\":[{\"type\":\"COLOR\",\"value\":\"흰색\"}]},{\"price\":1000,\"initialStock\":1,\"options\":[{\"type\":\"COLOR\",\"value\":\"흰색 \"}]}]"
            })
    @DisplayName("구매자가 SKU를 하나로 고를 수 없거나 값이 잘못된 등록은 저장하지 않는다")
    void rejectsInvalidSkus(String skus) throws Exception {
        register(
                        "key-1",
                        "{\"name\":\"티셔츠\",\"description\":\"설명\",\"skus\":" + skus + "}",
                        WHITE,
                        sellerBearer())
                .andExpect(status().isBadRequest());
        assertThat(count("product")).isZero();
    }

    @Test
    @DisplayName("PostgreSQL이 저장하지 못하는 NUL 문자는 등록과 수정 모두 400으로 거절한다")
    void rejectsNulCharacter() throws Exception {
        long productId = registered("key-1", shirt("티셔츠"), WHITE).path("productId").asLong();

        register("key-2", shirt("티\\u0000셔츠"), WHITE, sellerBearer())
                .andExpect(status().isBadRequest());
        update(productId, "{\"version\":1,\"description\":\"면\\u0000\"}", null)
                .andExpect(status().isBadRequest());
        assertThat(count("product")).isEqualTo(1);
    }

    @Test
    @DisplayName("등록 키와 이미지 파일이 올바르지 않으면 400으로 거절한다")
    void rejectsInvalidKeyAndImage() throws Exception {
        register(" ", shirt("티셔츠"), WHITE, sellerBearer()).andExpect(status().isBadRequest());
        register("k".repeat(65), shirt("티셔츠"), WHITE, sellerBearer())
                .andExpect(status().isBadRequest());
        register("key", shirt("티셔츠"), "text".getBytes(StandardCharsets.UTF_8), sellerBearer())
                .andExpect(status().isBadRequest());
        mvc.perform(get("/v1/product-images/..%2Fapplication.yml"))
                .andExpect(
                        result -> assertThat(result.getResponse().getStatus()).isBetween(400, 499));
        mvc.perform(get("/v1/product-images/" + "0".repeat(64) + ".png"))
                .andExpect(status().isNotFound());
    }

    /** 이전 Core에서 넘어온 상품 행. Catalog가 등록한 상품이 아니므로 판매자 목록에 나오지 않아야 한다. */
    private void legacyProduct(long productId, String name) {
        jdbc.update(
                "INSERT INTO product (id, name, description, main_image_id, main_image_url, seller_id, version, created_at, updated_at, sale_enabled) VALUES (?, ?, '설명', 1, '/api/commercecore/v1/product-images/1', ?, 99, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, TRUE)",
                productId,
                name,
                JwtTestTokens.SELLER);
    }

    private JsonNode registered(String key, String request, byte[] image) throws Exception {
        MockHttpServletResponse response =
                register(key, request, image, sellerBearer())
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse();
        return data(response);
    }

    private ResultActions register(String key, String request, byte[] image, String bearer)
            throws Exception {
        return mvc.perform(
                multipart("/v1/seller/products/registrations")
                        .file(json(request))
                        .file(new MockMultipartFile("file", "product.png", "image/png", image))
                        .header("X-Idempotency-Key", key)
                        .header("Authorization", bearer));
    }

    private ResultActions update(long productId, String request, byte[] image) throws Exception {
        var builder =
                multipart(HttpMethod.PATCH, "/v1/seller/products/" + productId).file(json(request));
        if (image != null) {
            builder.file(new MockMultipartFile("file", "product.png", "image/png", image));
        }
        return mvc.perform(builder.header("Authorization", sellerBearer()));
    }

    private ResultActions remove(long productId, int version, String bearer) throws Exception {
        return mvc.perform(
                delete("/v1/seller/products/" + productId + "?version=" + version)
                        .header("Authorization", bearer));
    }

    private ResultActions changePrice(long productId, long skuId, String body, String bearer)
            throws Exception {
        return mvc.perform(
                put("/v1/seller/products/%d/skus/%d/price".formatted(productId, skuId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("Authorization", bearer));
    }

    private ResultActions adjustStock(long productId, long skuId, String body) throws Exception {
        return mvc.perform(
                post("/v1/seller/products/%d/skus/%d/stock-adjustments".formatted(productId, skuId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header("Authorization", sellerBearer()));
    }

    private String message(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body).at("/error/message").asText();
    }

    private JsonNode sellerProducts(String query, String bearer) throws Exception {
        return data(
                listSellerProducts(query, bearer)
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse());
    }

    private ResultActions listSellerProducts(String query, String bearer) throws Exception {
        return mvc.perform(get("/v1/seller/products" + query).header("Authorization", bearer));
    }

    private JsonNode displays(String... items) throws Exception {
        return data(find("{\"items\":[" + String.join(",", items) + "]}", COMMERCECORE_KEY)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.success").value(true))
                        .andReturn()
                        .getResponse())
                .path("items");
    }

    private JsonNode detail(long productId) throws Exception {
        return data(
                mvc.perform(get("/v1/products/" + productId))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse());
    }

    private static JsonNode version(JsonNode displays, int version) {
        for (JsonNode display : displays) {
            if (display.path("version").asInt() == version) return display;
        }
        throw new AssertionError("응답에 버전이 없음: " + version);
    }

    private JsonNode currentDisplays(long... skuIds) throws Exception {
        return data(findCurrent("{\"skuIds\":" + Arrays.toString(skuIds) + "}", COMMERCECORE_KEY)
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse())
                .path("items");
    }

    private static JsonNode sku(JsonNode displays, long skuId) {
        for (JsonNode display : displays) {
            if (display.path("skuId").asLong() == skuId) return display;
        }
        throw new AssertionError("응답에 SKU가 없음: " + skuId);
    }

    private ResultActions find(String body, String token) throws Exception {
        return postInternal("/v1/internal/product-displays", body, token);
    }

    private ResultActions findCurrent(String body, String token) throws Exception {
        return postInternal("/v1/internal/product-displays/current", body, token);
    }

    private ResultActions postInternal(String path, String body, String token) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(token == null ? request : request.header("X-Service-Token", token));
    }

    private byte[] image(JsonNode display) throws Exception {
        String path = display.path("imageUrl").asText();
        assertThat(path).startsWith("/api/catalog/v1/product-images/");
        return mvc.perform(get(path.substring("/api/catalog".length())))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
    }

    private JsonNode data(MockHttpServletResponse response) throws Exception {
        return mapper.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("data");
    }

    private List<Integer> historyVersions(long productId) {
        return jdbc.queryForList(
                "SELECT product_version FROM product_display_history WHERE product_id = ? ORDER BY product_version",
                Integer.class,
                productId);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private static MockMultipartFile json(String request) {
        return new MockMultipartFile(
                "request", "", "application/json", request.getBytes(StandardCharsets.UTF_8));
    }

    private static String shirt(String name) {
        return """
        {"name":"%s","description":"면 100%%","skus":[{"price":19000,"initialStock":5,
         "options":[{"type":"SIZE","value":"M"},{"type":"COLOR","value":"흰색"}]}]}
        """
                .formatted(name);
    }

    private static String plain(String name) {
        return "{\"name\":\"%s\",\"description\":\"설명\",\"skus\":[{\"price\":1000,\"initialStock\":0}]}"
                .formatted(name);
    }

    private static String item(long skuId, long productId, int version) {
        return "{\"skuId\":%d,\"productId\":%d,\"version\":%d}"
                .formatted(skuId, productId, version);
    }

    private static String[] hundredItems(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(n -> item(n, 1, 1)).toArray(String[]::new);
    }

    private interface Request<T> {
        T send(int number) throws Exception;
    }

    private static <T> List<T> concurrently(int count, Request<T> request) throws Exception {
        CyclicBarrier start = new CyclicBarrier(count);
        try (var executor = Executors.newFixedThreadPool(count)) {
            List<Callable<T>> calls = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int number = i;
                calls.add(
                        () -> {
                            start.await();
                            return request.send(number);
                        });
            }
            List<T> results = new ArrayList<>();
            for (Future<T> result : executor.invokeAll(calls)) results.add(result.get());
            return results;
        }
    }

    private static byte[] png(int color) {
        try {
            var image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
            image.setRGB(0, 0, color);
            var output = new ByteArrayOutputStream();
            ImageIO.write(image, "png", output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 받은 요청을 기록하고 정한 상태 코드로 답한다. 0이면 응답 없이 연결을 끊는다. */
    private static final class CoreStub {
        private final List<Request> requests = new CopyOnWriteArrayList<>();
        private final HttpServer server;
        private volatile int status;

        private CoreStub() {
            try {
                server =
                        HttpServer.create(
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            server.createContext(
                    "/",
                    exchange -> {
                        requests.add(
                                new Request(
                                        exchange.getRequestMethod()
                                                + " "
                                                + exchange.getRequestURI().getPath(),
                                        exchange.getRequestHeaders().getFirst("X-Service-Token"),
                                        new String(
                                                exchange.getRequestBody().readAllBytes(),
                                                StandardCharsets.UTF_8)));
                        if (status != 0) exchange.sendResponseHeaders(status, -1);
                        exchange.close();
                    });
            server.start();
        }

        private void reset() {
            status = 204;
            requests.clear();
        }

        private String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        private Set<String> registeredSkus() {
            return requests.stream()
                    .map(Request::path)
                    .filter(path -> path.matches("PUT /v1/internal/skus/\\d+"))
                    .collect(Collectors.toSet());
        }

        private record Request(String path, String token, String body) {}
    }
}
