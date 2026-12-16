package com.shoppinglive.commercecore.sku.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shoppinglive.commercecore.CommerceCoreServiceApplication;
import com.shoppinglive.commercecore.security.MemberSecuritySupport;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.common.security.ServiceTokenAuthenticationFilter;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("postgres")
@SpringBootTest(
        classes = CommerceCoreServiceApplication.class,
        properties = {
            "CATALOG_COMMERCECORE_SERVICE_TOKEN=" + InternalSkuHttpPostgresTest.CATALOG_TOKEN,
            "shoppinglive.security.service-tokens.live=" + InternalSkuHttpPostgresTest.LIVE_TOKEN,
            "shoppinglive.outbox.relay.enabled=false",
            "commercecore.sku.inventory-snapshot-delay=1h"
        })
@AutoConfigureMockMvc
class InternalSkuHttpPostgresTest extends MemberSecuritySupport {
    private static final String API = "/v1/internal/skus/{skuId}";
    private static final String TOKEN_HEADER = ServiceTokenAuthenticationFilter.HEADER;
    private static final String SCHEMA =
            "sku_http_" + UUID.randomUUID().toString().replace("-", "");
    private static final String URL = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
    private static final String USER = System.getenv("COMMERCECORE_TEST_POSTGRES_USER");
    private static final String PASSWORD = System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD");
    static final String CATALOG_TOKEN = "test-catalog-token-for-sku-http-only";
    static final String LIVE_TOKEN = "test-live-token-for-sku-http-only-xx";

    @Autowired private MockMvc mvc;
    @Autowired private SkuRepository skuRepository;
    @Autowired private SkuService skuService;
    @Autowired private TransactionTemplate transactions;

    @DynamicPropertySource
    static void database(final DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> URL);
        properties.add("spring.datasource.username", () -> USER);
        properties.add("spring.datasource.password", () -> PASSWORD);
        properties.add("spring.datasource.hikari.schema", () -> SCHEMA);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @AfterAll
    static void removeTestSchema() throws Exception {
        try (final Connection connection = DriverManager.getConnection(URL, USER, PASSWORD);
                final Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Test
    @DisplayName("배포 환경이 쓰는 상태 확인 주소는 인증 없이 응답한다")
    void exposesHealthProbes() throws Exception {
        for (String probe : new String[] {"readiness", "liveness"}) {
            mvc.perform(get("/actuator/health/" + probe)).andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("같은 SKU를 재등록하면 최초 등록 시각과 현재 재고를 보존한다")
    void keepsCreationTimeAndStockOnRepeatedRegistration() throws Exception {
        final long skuId = 505;
        register(skuId, 12).andExpect(status().isCreated());
        final Instant createdAt = skuRepository.findById(skuId).orElseThrow().getCreatedAt();

        transactions.executeWithoutResult(
                status -> {
                    skuService.reserveForOrder(skuId, 3);
                    skuService.consume(skuId, 3);
                });
        register(skuId, 12).andExpect(status().isNoContent());

        mvc.perform(
                        get(API, skuId)
                                .header(TOKEN_HEADER, CATALOG_TOKEN)
                                .param("sellerId", "3f2a1c00-0000-4000-8000-000000000001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.available").value(7));
        assertThat(skuRepository.findById(skuId).orElseThrow().getCreatedAt()).isEqualTo(createdAt);
    }

    @Test
    @DisplayName("가격과 재고를 변경하고 판매를 종료하면 조회에 반영된다")
    void returnsUpdatedPriceAndStockAfterEndingSale() throws Exception {
        final long skuId = 506;
        register(skuId, 12).andExpect(status().isCreated());
        adjust(skuId, 2).andExpect(status().isNoContent());

        mvc.perform(
                        put(API + "/price", skuId)
                                .header(TOKEN_HEADER, CATALOG_TOKEN)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                {"sellerId":"3f2a1c00-0000-4000-8000-000000000001","price":20000}
                                """))
                .andExpect(status().isNoContent());

        mvc.perform(
                        put(API + "/sale-end", skuId)
                                .header(TOKEN_HEADER, CATALOG_TOKEN)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                {"sellerId":"3f2a1c00-0000-4000-8000-000000000001"}
                                """))
                .andExpect(status().isNoContent());

        mvc.perform(
                        get(API, skuId)
                                .header(TOKEN_HEADER, CATALOG_TOKEN)
                                .param("sellerId", "3f2a1c00-0000-4000-8000-000000000001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.price").value(20000))
                .andExpect(jsonPath("$.data.available").value(12))
                .andExpect(jsonPath("$.data.saleEnded").value(true));
    }

    @Test
    @DisplayName("누락되거나 유효하지 않은 토큰은 인증을 거절하고 다른 서비스의 접근은 금지한다")
    void requiresCatalogServiceToken() throws Exception {
        mvc.perform(get(API, 507).param("sellerId", "3f2a1c00-0000-4000-8000-000000000001"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
        mvc.perform(
                        get(API, 507)
                                .param("sellerId", "3f2a1c00-0000-4000-8000-000000000001")
                                .header(TOKEN_HEADER, "invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(
                        get(API, 507)
                                .param("sellerId", "3f2a1c00-0000-4000-8000-000000000001")
                                .header(TOKEN_HEADER, LIVE_TOKEN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("없는 SKU는 조회 실패를 반환하고 상품이나 판매자가 다르면 소유권 충돌을 반환한다")
    void returnsNotFoundOrOwnershipConflict() throws Exception {
        final long skuId = 508;
        mvc.perform(
                        get(API, skuId)
                                .header(TOKEN_HEADER, CATALOG_TOKEN)
                                .param("sellerId", "3f2a1c00-0000-4000-8000-000000000001"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        register(skuId, 12).andExpect(status().isCreated());
        register(skuId, 13)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));
        mvc.perform(
                        get(API, skuId)
                                .header(TOKEN_HEADER, CATALOG_TOKEN)
                                .param("sellerId", "3f2a1c00-0000-4000-8000-000000000002"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));
    }

    @Test
    @DisplayName("필수값 누락, UUID가 아닌 판매자 ID와 재고를 음수로 만드는 조정을 거부하고 수량을 보존한다")
    void rejectsInvalidInputAndPreservesStock() throws Exception {
        final long skuId = 509;
        register(skuId, 12).andExpect(status().isCreated());

        mvc.perform(
                        post(API + "/stock-adjustments", skuId)
                                .header(TOKEN_HEADER, CATALOG_TOKEN)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                {"sellerId":"3f2a1c00-0000-4000-8000-000000000001"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        mvc.perform(
                        put(API, skuId + 1)
                                .header(TOKEN_HEADER, CATALOG_TOKEN)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                {"productId":12,"sellerId":"seller","price":10000,"available":10}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        assertThat(skuRepository.existsById(skuId + 1)).isFalse();
        adjust(skuId, -11)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        mvc.perform(
                        get(API, 0)
                                .header(TOKEN_HEADER, CATALOG_TOKEN)
                                .param("sellerId", "3f2a1c00-0000-4000-8000-000000000001"))
                .andExpect(status().isBadRequest());
        assertThat(skuRepository.findById(skuId).orElseThrow().getAvailable()).isEqualTo(10);
    }

    private ResultActions register(final long skuId, final long productId) throws Exception {
        return mvc.perform(
                put(API, skuId)
                        .header(TOKEN_HEADER, CATALOG_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
                        {"productId":%d,"sellerId":"3f2a1c00-0000-4000-8000-000000000001","price":10000,"available":10}
                        """
                                        .formatted(productId)));
    }

    private ResultActions adjust(final long skuId, final int delta) throws Exception {
        return mvc.perform(
                post(API + "/stock-adjustments", skuId)
                        .header(TOKEN_HEADER, CATALOG_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
                        {"sellerId":"3f2a1c00-0000-4000-8000-000000000001","quantityDelta":%d}
                        """
                                        .formatted(delta)));
    }
}
