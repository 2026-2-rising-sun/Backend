package com.shoppinglive.commercecore.order.client.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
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
                  {"skuId":101,"name":"반팔 티셔츠","imageUrl":"https://cdn/1.png",
                   "options":[{"type":"COLOR","value":"흰색"}]}]},"error":null}
                """;
        Map<Long, ProductDisplay> products = client.findProducts(REQUESTED);
        assertThat(products)
                .containsOnly(
                        Map.entry(
                                101L,
                                new ProductDisplay(
                                        101,
                                        "반팔 티셔츠",
                                        "https://cdn/1.png",
                                        List.of(new ProductDisplay.Option("COLOR", "흰색")))));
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

    @ParameterizedTest(name = "HTTP {0}, 본문 {1}")
    @CsvSource(
            delimiter = '|',
            value = {"503|{}", "404|{}", "200|{}", "200|{\"data\":{}}", "200|깨진 응답"})
    @DisplayName("오류나 해석할 수 없는 응답을 없는 버전으로 처리하지 않는다")
    void distinguishesFailureFromMissingVersion(int status, String body) {
        replyStatus = status;
        replyBody = body;
        assertThatThrownBy(() -> client.findProducts(REQUESTED))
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
