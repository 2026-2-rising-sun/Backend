package com.shoppinglive.commercecore.client.catalog;

import com.shoppinglive.common.web.ServiceRestClientFactory;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class CatalogClient {
    private static final String PRODUCT_DISPLAYS = "/v1/internal/product-displays";
    private static final String CURRENT_PRODUCT_DISPLAYS = PRODUCT_DISPLAYS + "/current";
    // Catalog가 한 요청에서 받는 최대 개수다.
    private static final int MAX_PRODUCTS_PER_REQUEST = 100;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(2);

    private final RestClient restClient;

    public CatalogClient(
            RestClient.Builder builder,
            @Value("${commercecore.catalog-client.base-url}") String baseUrl,
            @Value("${commercecore.catalog-client.service-token}") String serviceToken) {
        this.restClient =
                ServiceRestClientFactory.create(
                        builder, baseUrl, serviceToken, CONNECT_TIMEOUT, READ_TIMEOUT);
    }

    /**
     * 상품 정보를 100개씩 나눠 조회해 요청한 상품 버전별로 반환한다. Catalog에 없는 버전은 결과에서 빠진다.
     *
     * @throws CatalogRequestFailedException 응답을 받지 못했거나 해석할 수 없을 때
     */
    public Map<ProductVersion, ProductDisplay> findProducts(List<ProductVersion> productVersions) {
        Map<ProductVersion, ProductDisplay> products = new HashMap<>();
        for (int from = 0; from < productVersions.size(); from += MAX_PRODUCTS_PER_REQUEST) {
            int to = Math.min(from + MAX_PRODUCTS_PER_REQUEST, productVersions.size());
            List<ProductVersion> requested = productVersions.subList(from, to);
            products.putAll(
                    matchProducts(requested, request(PRODUCT_DISPLAYS, new Request(requested))));
        }
        return products;
    }

    /**
     * 현재 상품 정보를 100개씩 나눠 조회해 SKU ID별로 반환한다. Catalog에 없는 SKU는 결과에서 빠진다.
     *
     * @throws CatalogRequestFailedException 응답을 받지 못했거나 해석할 수 없을 때
     */
    public Map<Long, ProductDisplay> findCurrentProducts(List<Long> skuIds) {
        Map<Long, ProductDisplay> products = new HashMap<>();
        for (int from = 0; from < skuIds.size(); from += MAX_PRODUCTS_PER_REQUEST) {
            int to = Math.min(from + MAX_PRODUCTS_PER_REQUEST, skuIds.size());
            CurrentRequest body = new CurrentRequest(skuIds.subList(from, to));
            for (ProductDisplay product : request(CURRENT_PRODUCT_DISPLAYS, body)) {
                products.put(product.skuId(), product);
            }
        }
        return products;
    }

    private List<ProductDisplay> request(String path, Object body) {
        Response response;
        try {
            response =
                    restClient
                            .post()
                            .uri(path)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(body)
                            .retrieve()
                            .body(Response.class);
        } catch (RestClientException failure) {
            throw new CatalogRequestFailedException(failure);
        }
        // 잘못된 응답을 '없는 상품'으로 처리하지 않는다.
        if (response == null || response.data() == null || response.data().items() == null) {
            throw new CatalogRequestFailedException("응답에 상품 목록이 없습니다.");
        }
        return response.data().items();
    }

    private Map<ProductVersion, ProductDisplay> matchProducts(
            List<ProductVersion> productVersions, List<ProductDisplay> products) {
        Map<ProductVersion, ProductDisplay> matched = new HashMap<>();
        for (ProductDisplay product : products) {
            // 응답 순서는 정해져 있지 않고, 같은 SKU의 여러 버전이 함께 올 수 있다.
            ProductVersion requested =
                    productVersions.stream()
                            .filter(
                                    productVersion ->
                                            productVersion.skuId() == product.skuId()
                                                    && productVersion.version()
                                                            == product.version())
                            .findFirst()
                            .orElseThrow(
                                    () ->
                                            new CatalogRequestFailedException(
                                                    "요청하지 않은 상품 버전이 응답에 있습니다."));
            matched.put(requested, product);
        }
        return matched;
    }

    private record Request(List<ProductVersion> items) {}

    private record CurrentRequest(List<Long> skuIds) {}

    private record Response(Data data) {}

    private record Data(List<ProductDisplay> items) {}
}
