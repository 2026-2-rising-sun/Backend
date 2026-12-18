package com.shoppinglive.commercecore.client.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.client.RestClient;

class CatalogClientTest {
    private static final List<ProductVersion> REQUESTED =
            List.of(new ProductVersion(101, 10, 1), new ProductVersion(102, 11, 3));

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer catalog;
    private CatalogClient client;
    private int replyStatus = 200;
    private String replyBody;
    private final List<Integer> requestedItemCounts = new ArrayList<>();
    private String requestPath;
    private String requestToken;
    private String requestBody;

    @BeforeEach
    void startCatalog() throws IOException {
        catalog = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        catalog.createContext(
                "/",
                exchange -> {
                    requestPath =
                            exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
                    requestToken = exchange.getRequestHeaders().getFirst("X-Service-Token");
                    requestBody =
                            new String(
                                    exchange.getRequestBody().readAllBytes(),
                                    StandardCharsets.UTF_8);
                    requestedItemCounts.add(
                            objectMapper.readTree(requestBody).elements().next().size());
                    byte[] body = replyBody.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(replyStatus, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
        catalog.start();
        client =
                new CatalogClient(
                        RestClient.builder(),
                        "http://localhost:" + catalog.getAddress().getPort(),
                        "token");
    }

    @AfterEach
    void stopCatalog() {
        catalog.stop(0);
    }

    @Test
    @DisplayName("여러 상품을 한 번에 조회하고 Catalog에 없는 버전은 결과에서 뺀다")
    void findsProductsInOneRequest() throws Exception {
        replyBody =
                """
                {"success":true,"data":{"items":[
                  {"skuId":101,"version":1,"name":"반팔 티셔츠","imageUrl":"https://cdn/1.png",
                   "orderable":false,"options":[{"type":"COLOR","value":"흰색"}]}]},"error":null}
                """;
        Map<ProductVersion, ProductDisplay> products = client.findProducts(REQUESTED);
        assertThat(products)
                .containsOnly(
                        Map.entry(
                                REQUESTED.getFirst(),
                                new ProductDisplay(
                                        101,
                                        1,
                                        "반팔 티셔츠",
                                        "https://cdn/1.png",
                                        false,
                                        List.of(new ProductDisplay.Option("COLOR", "흰색")),
                                        null,
                                        null)));
        assertThat(requestPath).isEqualTo("POST /v1/internal/product-displays");
        assertThat(requestToken).isEqualTo("token");
        assertThat(objectMapper.readTree(requestBody))
                .isEqualTo(
                        objectMapper.readTree(
                                """
                                {"items":[{"skuId":101,"productId":10,"version":1},
                                          {"skuId":102,"productId":11,"version":3}]}
                                """));
    }

    @Test
    @DisplayName("같은 SKU의 두 버전을 함께 조회하면 응답 순서와 관계없이 각 버전의 정보를 찾는다")
    void matchesVersionsOfSameSku() {
        ProductVersion first = new ProductVersion(101, 10, 1);
        ProductVersion second = new ProductVersion(101, 10, 2);
        replyBody =
                """
                {"data":{"items":[
                  {"skuId":101,"version":2,"name":"겨울 티셔츠","imageUrl":"https://cdn/2.png","orderable":true,"options":[]},
                  {"skuId":101,"version":1,"name":"기본 티셔츠","imageUrl":"https://cdn/1.png","orderable":true,"options":[]}]}}
                """;
        Map<ProductVersion, ProductDisplay> products = client.findProducts(List.of(first, second));
        assertThat(products).hasSize(2);
        assertThat(products.get(first).name()).isEqualTo("기본 티셔츠");
        assertThat(products.get(second).name()).isEqualTo("겨울 티셔츠");
    }

    @Test
    @DisplayName("상품이 100개를 넘으면 100개씩 나눠 조회한다")
    void splitsRequestsByCatalogLimit() {
        replyBody = "{\"data\":{\"items\":[]}}";
        client.findProducts(
                LongStream.rangeClosed(1, 201)
                        .mapToObj(skuId -> new ProductVersion(skuId, 10, 1))
                        .toList());
        assertThat(requestedItemCounts).containsExactly(100, 100, 1);
    }

    @Test
    @DisplayName("현재 상품 정보를 SKU ID로 100개씩 나눠 조회하고 없는 SKU는 결과에서 뺀다")
    void findsCurrentProducts() throws Exception {
        replyBody =
                """
                {"data":{"items":[{"skuId":7,"version":3,"name":"양말","imageUrl":"https://cdn/7.png",
                  "orderable":true,"options":[],"originalPrice":12000,"brandName":"모던삭스"}]}}
                """;
        Map<Long, ProductDisplay> products =
                client.findCurrentProducts(LongStream.rangeClosed(1, 101).boxed().toList());
        assertThat(products).containsOnlyKeys(7L);
        assertThat(products.get(7L).version()).isEqualTo(3);
        assertThat(products.get(7L).originalPrice()).isEqualTo(12000L);
        assertThat(products.get(7L).brandName()).isEqualTo("모던삭스");
        assertThat(requestedItemCounts).containsExactly(100, 1);
        assertThat(requestPath).isEqualTo("POST /v1/internal/product-displays/current");
        assertThat(objectMapper.readTree(requestBody))
                .isEqualTo(objectMapper.readTree("{\"skuIds\":[101]}"));
    }

    @ParameterizedTest(name = "HTTP {0}, 본문 {1}")
    @CsvSource(
            delimiter = '|',
            value = {
                "503|{}",
                "404|{}",
                "200|{}",
                "200|{\"data\":{}}",
                "200|깨진 응답",
                "200|{\"data\":{\"items\":[{\"skuId\":101,\"orderable\":true}]}}",
                "200|{\"data\":{\"items\":[{\"skuId\":101,\"version\":1}]}}"
            })
    @DisplayName("오류나 해석할 수 없는 응답을 없는 버전으로 처리하지 않는다")
    void distinguishesFailureFromMissingVersion(int status, String body) {
        replyStatus = status;
        replyBody = body;
        assertThatThrownBy(() -> client.findProducts(REQUESTED))
                .isInstanceOf(CatalogRequestFailedException.class);
        assertThatThrownBy(() -> client.findCurrentProducts(List.of(101L)))
                .isInstanceOf(CatalogRequestFailedException.class);
    }

    @Test
    @DisplayName("Catalog에 연결할 수 없으면 조회 실패로 알린다")
    void reportsConnectionFailure() {
        catalog.stop(0);
        assertThatThrownBy(() -> client.findProducts(REQUESTED))
                .isInstanceOf(CatalogRequestFailedException.class);
    }
}
