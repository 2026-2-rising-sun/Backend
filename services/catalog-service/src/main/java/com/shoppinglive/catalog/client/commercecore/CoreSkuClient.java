package com.shoppinglive.catalog.client.commercecore;

import com.shoppinglive.common.web.ServiceRestClientFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Core의 SKU 등록과 판매 종료. 두 요청 모두 다시 보내도 결과가 같다. */
@Component
public class CoreSkuClient {
    private final RestClient restClient;

    public CoreSkuClient(RestClient.Builder builder, SalesClientProperties properties) {
        this.restClient =
                ServiceRestClientFactory.create(
                        builder,
                        properties.baseUrl(),
                        properties.serviceToken(),
                        properties.connectTimeout(),
                        properties.readTimeout());
    }

    /** 이미 등록한 SKU면 Core는 현재 가격과 재고를 바꾸지 않는다. */
    public void register(long skuId, long productId, String sellerId, long price, int available) {
        put(
                "/v1/internal/skus/{skuId}",
                skuId,
                new Registration(productId, sellerId, price, available));
    }

    public void endSale(long skuId, String sellerId) {
        put("/v1/internal/skus/{skuId}/sale-end", skuId, new SaleEnd(sellerId));
    }

    private void put(String path, long skuId, Object body) {
        try {
            restClient
                    .put()
                    .uri(path, skuId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException failure) {
            throw new CoreSkuRequestException(reasonOf(failure.getStatusCode()), failure);
        } catch (RestClientException failure) {
            throw new CoreSkuRequestException(CoreSkuRequestException.Reason.UNAVAILABLE, failure);
        }
    }

    private static CoreSkuRequestException.Reason reasonOf(HttpStatusCode status) {
        if (status.value() == 401 || status.value() == 403) {
            return CoreSkuRequestException.Reason.UNAVAILABLE;
        }
        return status.is5xxServerError()
                ? CoreSkuRequestException.Reason.SERVER_ERROR
                : CoreSkuRequestException.Reason.REJECTED;
    }

    private record Registration(long productId, String sellerId, long price, int available) {}

    private record SaleEnd(String sellerId) {}
}
