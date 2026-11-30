package com.shoppinglive.commercecore.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.sales.entity.SalesStatus;
import com.shoppinglive.commercecore.sales.repository.SalesJpaRepository;
import com.shoppinglive.commercecore.sales.repository.SalesStockJpaRepository;
import com.shoppinglive.commercecore.support.CommerceCoreSecurityTestSupport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** 실제 서블릿 요청으로 MockMvc가 실행하지 않는 sendError와 ERROR 재디스패치를 확인한다. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "server.address=127.0.0.1",
            "spring.datasource.url=jdbc:h2:mem:commerce_firewall;DB_CLOSE_DELAY=-1;MODE=PostgreSQL"
        })
class FirewallRejectionHttpTest extends CommerceCoreSecurityTestSupport {
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired SalesJpaRepository sales;
    @Autowired SalesStockJpaRepository stocks;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired com.shoppinglive.commercecore.sku.service.SkuService skus;
    private Long saleId;

    @BeforeEach
    void seed() {
        com.shoppinglive.commercecore.sku.SkuFixtures.product(jdbc, 123L, SELLER);
        saleId =
                com.shoppinglive.commercecore.sku.SkuFixtures.insert(
                        jdbc, 123, 1000, SalesStatus.ON_SALE, 10, 0);
    }

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM sku");
        jdbc.update("DELETE FROM product WHERE id=123");
        stocks.deleteAll();
        sales.deleteAll();
    }

    @DisplayName("경로 중간의 ID 누락을 인증 실패로 처리하지 않는다")
    @Test
    void missingMiddleIdDoesNotBecomeAnAuthenticationFailure() throws Exception {
        for (String token : new String[] {null, sellerBearer(), "Bearer invalid"}) {
            expect(request("GET", "/v1/sales//stock", token), 400, "INVALID_REQUEST");
            expect(request("PATCH", "/v1/sales//price", token), 400, "INVALID_REQUEST");
        }
        unchanged();
    }

    @DisplayName("중복 슬래시를 정상 판매자 변경 경로로 정규화하지 않는다")
    @Test
    void duplicateSlashesCannotBeNormalizedIntoAValidSellerMutation() throws Exception {
        expect(
                request("GET", "/v1//sales/" + saleId + "/stock", sellerBearer()),
                400,
                "INVALID_REQUEST");
        expect(
                request("PATCH", "/v1/sales//" + saleId + "/price", sellerBearer()),
                400,
                "INVALID_REQUEST");
        unchanged();
    }

    @DisplayName("인코딩된 퍼센트는 보안 방화벽에서 계속 거절한다")
    @Test
    void encodedPercentRemainsRejectedByTheSecurityFirewall() throws Exception {
        expect(request("PATCH", "/v1/sales/%252F/price", sellerBearer()), 400, "INVALID_REQUEST");
        unchanged();
    }

    @DisplayName("인코딩된 슬래시는 애플리케이션 진입 전에 컨테이너에서 거절한다")
    @ParameterizedTest
    @ValueSource(strings = {"%2F", "%2f"})
    void containerRejectsEncodedSlashesBeforeTheApplication(String slash) throws Exception {
        // Tomcat은 기본적으로 인코딩된 슬래시를 서블릿 필터와 JSON 처리 전에 거부한다.
        assertThat(request("PATCH", "/v1/sales/" + slash + "/price", sellerBearer()).statusCode())
                .isEqualTo(400);
        unchanged();
    }

    @DisplayName("정상 경로의 인증·권한과 판매자 성공 응답을 유지한다")
    @Test
    void normalRoutesKeepAuthenticationAuthorizationAndSellerSuccess() throws Exception {
        String path = "/v1/sales/" + saleId + "/stock";
        expect(request("GET", path, null), 401, "UNAUTHORIZED");
        expect(request("GET", path, "Bearer invalid"), 401, "UNAUTHORIZED");
        expect(request("GET", path, bearer(MEMBER_A)), 403, "FORBIDDEN");
        assertThat(request("GET", path, sellerBearer()).statusCode()).isEqualTo(200);
        assertThat(request("GET", "/actuator/health/liveness", null).statusCode()).isEqualTo(200);
        unchanged();
    }

    private void unchanged() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sku", Long.class)).isEqualTo(1);
        assertThat(skus.findBySkuIds(java.util.List.of(saleId)).getFirst().price())
                .isEqualTo(1000L);
        assertThat(skus.findBySkuIds(java.util.List.of(saleId)).getFirst().available())
                .isEqualTo(10);
        assertThat(skus.findBySkuIds(java.util.List.of(saleId)).getFirst().reserved()).isZero();
    }

    private HttpResponse<String> request(String method, String path, String bearer)
            throws Exception {
        HttpRequest.BodyPublisher requestBody;
        if (method.equals("PATCH")) {
            requestBody = HttpRequest.BodyPublishers.ofString("{\"price\":2000}");
        } else {
            requestBody = HttpRequest.BodyPublishers.noBody();
        }
        var request =
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .timeout(Duration.ofSeconds(5))
                        .header("Accept", "application/json")
                        .header("Content-Type", "application/json")
                        .method(method, requestBody);
        if (bearer != null) {
            request.header("Authorization", bearer);
        }
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private void expect(HttpResponse<String> response, int status, String code) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        JsonNode body = mapper.readTree(response.body());
        assertThat(body.path("success").asBoolean()).isFalse();
        assertThat(body.path("data").isNull()).isTrue();
        assertThat(body.path("error").path("code").asText()).isEqualTo(code);
        assertThat(body.path("error").path("requestId").asText())
                .isNotBlank()
                .isEqualTo(response.headers().firstValue("X-Request-Id").orElseThrow());
        if (status == 400) {
            assertThat(response.headers().firstValue("WWW-Authenticate")).isEmpty();
        }
    }
}
