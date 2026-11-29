package com.shoppinglive.live.client.commercecore;

import com.fasterxml.jackson.databind.JsonNode;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 판매자 Bearer 를 그대로 전달해 CommerceCore 의 본인 상품 목록을 전부 읽는다. 방송 통계에서 매출을 세는 상품 범위의 기준이다. 일부만 읽은 결과로 통계를
 * 내지 않도록 어느 페이지든 실패하면 503 이다.
 */
@Component
public class SellerProductClient {
    private static final int PAGE_SIZE = 100;
    private final RestClient client;

    public SellerProductClient(
            RestClient.Builder builder,
            @Value("${live.products.commercecore-url:}") String commercecoreUrl) {
        var http =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(1))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(3));
        client =
                commercecoreUrl.isBlank()
                        ? null
                        : builder.clone().baseUrl(commercecoreUrl).requestFactory(factory).build();
    }

    /** 상품 ID → 상품명. CommerceCore 의 최신 등록순을 유지하며 삭제한 상품은 Core 목록에 없다. */
    public Map<Long, String> ownProducts(String authorization) {
        if (client == null) throw unavailable();
        Map<Long, String> products = new LinkedHashMap<>();
        int totalPages = 1;
        for (int page = 0; page < totalPages; page++) {
            JsonNode data = page(authorization, page);
            JsonNode items = data.path("items");
            JsonNode total = data.path("totalPages");
            if (!items.isArray() || !total.canConvertToInt()) throw unavailable();
            for (JsonNode item : items) {
                JsonNode id = item.path("productId");
                if (!id.canConvertToLong() || !item.path("name").isTextual()) throw unavailable();
                products.put(id.longValue(), item.path("name").textValue());
            }
            totalPages = total.intValue();
        }
        return products;
    }

    private JsonNode page(String authorization, int page) {
        try {
            JsonNode body =
                    client.get()
                            .uri("/v1/seller/products?page={page}&size={size}", page, PAGE_SIZE)
                            .header("Authorization", authorization)
                            .retrieve()
                            .body(JsonNode.class);
            if (body == null || !body.path("success").asBoolean()) throw unavailable();
            return body.path("data");
        } catch (RestClientException failure) {
            throw unavailable();
        }
    }

    private BusinessException unavailable() {
        return new BusinessException(
                ErrorCode.SERVICE_UNAVAILABLE, "판매자 상품을 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.");
    }
}
