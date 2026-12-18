package com.shoppinglive.commercecore.cart.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shoppinglive.commercecore.CommerceCoreServiceApplication;
import com.shoppinglive.commercecore.cart.service.CartService;
import com.shoppinglive.commercecore.client.catalog.CatalogClient;
import com.shoppinglive.commercecore.client.catalog.CatalogRequestFailedException;
import com.shoppinglive.commercecore.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.client.catalog.ProductVersion;
import com.shoppinglive.commercecore.security.MemberSecuritySupport;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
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
            "shoppinglive.outbox.relay.enabled=false",
            "commercecore.sku.inventory-snapshot-delay=1h"
        })
@AutoConfigureMockMvc
class CartApiPostgresTest extends MemberSecuritySupport {
    private static final String ITEMS = "/v1/cart/items";
    private static final String ITEM = ITEMS + "/{skuId}";
    private static final UUID SELLER_ID = UUID.fromString("3f2a1c00-0000-4000-8000-000000000001");
    private static final AtomicLong SKU_IDS = new AtomicLong(1000);
    private static final String SCHEMA =
            "cart_api_" + UUID.randomUUID().toString().replace("-", "");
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
    @Autowired private CartService cartService;
    @MockitoBean private CatalogClient catalogClient;

    private final UUID memberId = UUID.randomUUID();
    private final long skuId = SKU_IDS.incrementAndGet();

    @BeforeEach
    void registerProduct() {
        // 재고 5개, 1,000원
        skuService.registerSku(skuId, 8, SELLER_ID, 1000, 5);
        stubProduct(true);
    }

    private void stubProduct(boolean orderable) {
        ProductDisplay product =
                new ProductDisplay(
                        skuId,
                        3,
                        "반팔 티셔츠",
                        "https://cdn/1.png",
                        orderable,
                        List.of(new ProductDisplay.Option("COLOR", "흰색")),
                        2000L,
                        "모던웨어");
        doReturn(Map.of(skuId, product)).when(catalogClient).findCurrentProducts(anyList());
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String body)
            throws Exception {
        return sendAs(memberId, request, body);
    }

    private ResultActions sendAs(UUID member, MockHttpServletRequestBuilder request, String body)
            throws Exception {
        return mvc.perform(
                request.header(HttpHeaders.AUTHORIZATION, bearer(member.toString(), "USER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body));
    }

    private ResultActions add(int quantity) throws Exception {
        return send(post(ITEMS), "{\"skuId\":%d,\"quantity\":%d}".formatted(skuId, quantity));
    }

    private ResultActions changeQuantity(int quantity) throws Exception {
        return send(patch(ITEM, skuId), "{\"quantity\":%d}".formatted(quantity));
    }

    private void expectStatus(String itemStatus) throws Exception {
        send(get(ITEMS), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].status").value(itemStatus));
    }

    private static void expectError(ResultActions result, int status, String code)
            throws Exception {
        result.andExpect(status().is(status)).andExpect(jsonPath("$.error.code").value(code));
    }

    @Test
    @DisplayName("담은 상품을 현재 가격·재고·상품 정보와 함께 보여주고 수량 변경과 삭제를 반영한다")
    void managesCart() throws Exception {
        add(2).andExpect(status().isCreated()).andExpect(jsonPath("$.data.quantity").value(2));
        skuService.changePrice(skuId, SELLER_ID, 1500);
        send(get(ITEMS), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].skuId").value(skuId))
                .andExpect(jsonPath("$.data.items[0].productId").value(8))
                .andExpect(jsonPath("$.data.items[0].sellerId").value(SELLER_ID.toString()))
                .andExpect(jsonPath("$.data.items[0].originalPrice").value(2000))
                .andExpect(jsonPath("$.data.items[0].brandName").value("모던웨어"))
                .andExpect(jsonPath("$.data.items[0].quantity").value(2))
                .andExpect(jsonPath("$.data.items[0].unitPrice").value(1500))
                .andExpect(jsonPath("$.data.items[0].available").value(5))
                .andExpect(jsonPath("$.data.items[0].status").value("ORDERABLE"))
                .andExpect(jsonPath("$.data.items[0].product.version").value(3))
                .andExpect(jsonPath("$.data.items[0].product.name").value("반팔 티셔츠"))
                .andExpect(jsonPath("$.data.items[0].product.options[0].value").value("흰색"));

        changeQuantity(4)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.quantity").value(4));
        send(delete(ITEM, skuId), "").andExpect(status().isNoContent());
        send(get(ITEMS), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    @DisplayName("이미 담은 상품을 다시 담으면 거절하고 기존 수량을 유지한다")
    void rejectsDuplicateItem() throws Exception {
        add(2).andExpect(status().isCreated());
        expectError(add(1), 409, "ALREADY_IN_CART");
        assertThat(cartService.listItems(memberId).getFirst().quantity()).isEqualTo(2);
    }

    @Test
    @DisplayName("재고가 담은 수량보다 적은 상품과 판매하지 않는 상품을 구분한다")
    void distinguishesUnavailableItems() throws Exception {
        add(5).andExpect(status().isCreated());
        expectStatus("ORDERABLE");
        changeQuantity(6).andExpect(status().isOk());
        expectStatus("OUT_OF_STOCK");
        stubProduct(false);
        expectStatus("NOT_ORDERABLE");
        stubProduct(true);
        skuService.endSale(skuId, SELLER_ID);
        expectStatus("NOT_ORDERABLE");
        when(catalogClient.findCurrentProducts(anyList())).thenReturn(Map.of());
        send(get(ITEMS), "")
                .andExpect(jsonPath("$.data.items[0].status").value("NOT_ORDERABLE"))
                .andExpect(jsonPath("$.data.items[0].product").isEmpty());
    }

    @Test
    @DisplayName("판매자가 다른 상품은 항목마다 sellerId가 다르고 Catalog에 정가·브랜드가 없으면 null이다")
    void showsSellerPerItem() throws Exception {
        UUID otherSeller = UUID.fromString("3f2a1c00-0000-4000-8000-000000000002");
        long otherSkuId = SKU_IDS.incrementAndGet();
        skuService.registerSku(otherSkuId, 9, otherSeller, 2000, 5);
        doReturn(
                        Map.of(
                                skuId,
                                new ProductDisplay(
                                        skuId, 3, "티셔츠", null, true, List.of(), 2000L, "모던웨어"),
                                otherSkuId,
                                new ProductDisplay(
                                        otherSkuId, 1, "양말", null, true, List.of(), null, null)))
                .when(catalogClient)
                .findCurrentProducts(anyList());
        add(1).andExpect(status().isCreated());
        send(post(ITEMS), "{\"skuId\":%d,\"quantity\":1}".formatted(otherSkuId))
                .andExpect(status().isCreated());
        send(get(ITEMS), "")
                .andExpect(
                        jsonPath("$.data.items[?(@.skuId==%d)].sellerId".formatted(skuId))
                                .value(SELLER_ID.toString()))
                .andExpect(
                        jsonPath("$.data.items[?(@.skuId==%d)].sellerId".formatted(otherSkuId))
                                .value(otherSeller.toString()))
                .andExpect(
                        jsonPath("$.data.items[?(@.skuId==%d)].originalPrice".formatted(otherSkuId))
                                .value(org.hamcrest.Matchers.contains((Object) null)))
                .andExpect(
                        jsonPath("$.data.items[?(@.skuId==%d)].brandName".formatted(otherSkuId))
                                .value(org.hamcrest.Matchers.contains((Object) null)));
    }

    @Test
    @DisplayName("상품 정보를 조회하지 못하면 장바구니를 보여주지 않고 담은 상품은 유지한다")
    void hidesCartWithoutProducts() throws Exception {
        add(2).andExpect(status().isCreated());
        when(catalogClient.findCurrentProducts(anyList()))
                .thenThrow(new CatalogRequestFailedException("HTTP 503"));
        expectError(send(get(ITEMS), ""), 503, "SERVICE_UNAVAILABLE");
        stubProduct(true);
        expectStatus("ORDERABLE");
    }

    @Test
    @DisplayName("장바구니에서 고른 상품을 응답의 버전으로 주문할 수 있다")
    void ordersFromCart() throws Exception {
        add(2).andExpect(status().isCreated());
        ProductVersion version = new ProductVersion(skuId, 8, 3);
        ProductDisplay product = catalogClient.findCurrentProducts(List.of(skuId)).get(skuId);
        when(catalogClient.findProducts(any())).thenReturn(Map.of(version, product));
        String order =
                """
                {"cartOrder":true,"items":[{"skuId":%d,"productVersion":3,"quantity":%d}]}
                """;
        send(
                        post("/v1/orders").header("X-Idempotency-Key", "cart-order"),
                        order.formatted(skuId, 2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paymentAmount").value(5000));
        expectError(
                send(
                        post("/v1/orders").header("X-Idempotency-Key", "changed"),
                        order.formatted(skuId, 1)),
                409,
                "CONFLICT");
    }

    @Test
    @DisplayName("로그인이 필요하고 다른 회원의 장바구니는 보거나 바꿀 수 없다")
    void isolatesMembers() throws Exception {
        mvc.perform(get(ITEMS)).andExpect(status().isUnauthorized());
        add(2).andExpect(status().isCreated());
        UUID other = UUID.randomUUID();
        sendAs(other, get(ITEMS), "").andExpect(jsonPath("$.data.items").isEmpty());
        expectError(sendAs(other, patch(ITEM, skuId), "{\"quantity\":1}"), 404, "NOT_FOUND");
        expectError(sendAs(other, delete(ITEM, skuId), ""), 404, "NOT_FOUND");
        assertThat(cartService.listItems(memberId).getFirst().quantity()).isEqualTo(2);
    }

    @Test
    @DisplayName("없는 상품과 잘못된 수량을 거절한다")
    void rejectsInvalidRequests() throws Exception {
        expectError(send(post(ITEMS), "{\"skuId\":999999,\"quantity\":1}"), 404, "NOT_FOUND");
        expectError(add(0), 400, "INVALID_REQUEST");
        expectError(send(post(ITEMS), "{\"quantity\":1}"), 400, "INVALID_REQUEST");
        add(1).andExpect(status().isCreated());
        expectError(changeQuantity(-1), 400, "INVALID_REQUEST");
        expectError(send(patch(ITEM, skuId), "{}"), 400, "INVALID_REQUEST");
        expectError(send(delete(ITEM, 0), ""), 400, "INVALID_REQUEST");
    }
}
