package com.shoppinglive.commercecore.order.client.catalog;

import com.shoppinglive.common.web.ServiceRestClientFactory;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class CatalogClient {
    private static final String PRODUCT_DISPLAYS = "/v1/internal/product-displays";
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
     * 상품 정보를 한 번에 조회해 SKU ID별로 반환한다. Catalog에 없는 버전은 결과에서 빠진다.
     *
     * @throws CatalogRequestFailedException 응답을 받지 못했거나 해석할 수 없을 때
     */
    public Map<Long, ProductDisplay> findProducts(List<ProductVersion> productVersions) {
        Response response;
        try {
            response =
                    restClient
                            .post()
                            .uri(PRODUCT_DISPLAYS)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(new Request(productVersions))
                            .retrieve()
                            .body(Response.class);
        } catch (RestClientException failure) {
            throw new CatalogRequestFailedException(failure);
        }
        // 잘못된 응답을 '없는 버전'으로 처리하지 않는다.
        if (response == null || response.data() == null || response.data().items() == null) {
            throw new CatalogRequestFailedException("응답에 상품 목록이 없습니다.");
        }
        return response.data().items().stream()
                .collect(Collectors.toMap(ProductDisplay::skuId, Function.identity()));
    }

    private record Request(List<ProductVersion> items) {}

    private record Response(Data data) {}

    private record Data(List<ProductDisplay> items) {}
}
