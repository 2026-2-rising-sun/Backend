package com.shoppinglive.catalog.product.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shoppinglive.catalog.product.event.SkuChangeEventMessage.InvalidMessageException;
import com.shoppinglive.catalog.product.event.SkuChangeEventMessage.Type;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class SkuChangeEventMessageTest {
    // 값은 contracts/events/commerce-catalog-sku-changes.yaml의 예시와 같다.
    private static final String PRICE =
            """
            {"eventId":"67b2d053-9bf1-4327-837f-42d0c0858871","eventType":"SkuPriceChanged","schemaVersion":1,
             "source":"commercecore-service","aggregateId":"sku:505","occurredAt":"2026-12-13T01:00:00Z",
             "payload":{"skuId":505,"price":20000,"priceVersion":1}}
            """;
    private static final String STOCK =
            """
            {"eventId":"35d4ce97-dbe8-4866-b7eb-acde979c8668","eventType":"SkuInventorySnapshotChanged","schemaVersion":1,
             "source":"commercecore-service","aggregateId":"sku:505","occurredAt":"2026-12-13T01:01:00Z",
             "payload":{"skuId":505,"available":9,"inventoryVersion":2}}
            """;

    @Test
    @DisplayName("계약 예시의 가격과 재고를 읽는다")
    void readsContractExamples() {
        assertThat(SkuChangeEventMessage.parse("sku:505", PRICE))
                .contains(new SkuChangeEventMessage(505, Type.PRICE, 20000));
        assertThat(SkuChangeEventMessage.parse("sku:505", STOCK))
                .contains(new SkuChangeEventMessage(505, Type.STOCK, 9));
    }

    @Test
    @DisplayName("Catalog가 쓰지 않는 이벤트는 건너뛴다")
    void skipsUnusedEvent() {
        assertThat(
                        SkuChangeEventMessage.parse(
                                "sku:505", PRICE.replace("SkuPriceChanged", "SkuRestocked")))
                .isEmpty();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "null", "[]", "{", "{}"})
    @DisplayName("비어 있거나 JSON 객체가 아니면 거절한다")
    void rejectsBrokenMessage(String raw) {
        assertInvalid("sku:505", raw);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "\"schemaVersion\":1|\"schemaVersion\":2",
                "commercecore-service|other-service",
                "67b2d053-9bf1-4327-837f-42d0c0858871|not-uuid",
                "2026-12-13T01:00:00Z|yesterday",
                "\"aggregateId\":\"sku:505\"|\"aggregateId\":\"sku:506\"",
                "\"skuId\":505|\"skuId\":506",
                "\"price\":20000|\"price\":0",
                "\"price\":20000|\"price\":\"20000\"",
                "\"price\":20000|\"price\":1.5",
                "\"priceVersion\":1|\"priceVersion\":0"
            })
    @DisplayName("계약과 다른 봉투와 가격은 거절한다")
    void rejectsContractViolation(String valid, String broken) {
        String raw = PRICE.replace(valid, broken);
        assertThat(raw).isNotEqualTo(PRICE);
        assertInvalid("sku:505", raw);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "2147483648", "null"})
    @DisplayName("범위를 벗어난 재고는 거절한다")
    void rejectsInvalidStock(String available) {
        assertInvalid("sku:505", STOCK.replace("\"available\":9", "\"available\":" + available));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"505", "sku:506"})
    @DisplayName("메시지 키가 SKU와 다르면 순서를 보장할 수 없으므로 거절한다")
    void rejectsWrongKey(String key) {
        assertInvalid(key, PRICE);
    }

    private static void assertInvalid(String key, String raw) {
        assertThatThrownBy(() -> SkuChangeEventMessage.parse(key, raw))
                .isInstanceOf(InvalidMessageException.class);
    }
}
