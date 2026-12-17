package com.shoppinglive.catalog.client.commercecore;

import com.shoppinglive.common.web.ServiceRestClientFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Core의 SKU 등록·가격 변경·재고 조정·판매 종료. 재고 조정만 다시 보내면 한 번 더 적용된다. */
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
        send(
                HttpMethod.PUT,
                "/v1/internal/skus/{skuId}",
                skuId,
                new Registration(productId, sellerId, price, available));
    }

    public void endSale(long skuId, String sellerId) {
        send(HttpMethod.PUT, "/v1/internal/skus/{skuId}/sale-end", skuId, new SaleEnd(sellerId));
    }

    public void changePrice(long skuId, String sellerId, long price) {
        send(
                HttpMethod.PUT,
                "/v1/internal/skus/{skuId}/price",
                skuId,
                new PriceChange(sellerId, price));
    }

    public void adjustStock(long skuId, String sellerId, int quantityDelta) {
        send(
                HttpMethod.POST,
                "/v1/internal/skus/{skuId}/stock-adjustments",
                skuId,
                new StockAdjustment(sellerId, quantityDelta));
    }

    private void send(HttpMethod method, String path, long skuId, Object body) {
        try {
            restClient
                    .method(method)
                    .uri(path, skuId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException failure) {
            HttpStatusCode status = failure.getStatusCode();
            throw new CoreSkuRequestException(reasonOf(status), status.value(), failure);
        } catch (RestClientException failure) {
            throw new CoreSkuRequestException(
                    CoreSkuRequestException.Reason.UNAVAILABLE, 0, failure);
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

    private record PriceChange(String sellerId, long price) {}

    private record StockAdjustment(String sellerId, int quantityDelta) {}
}
