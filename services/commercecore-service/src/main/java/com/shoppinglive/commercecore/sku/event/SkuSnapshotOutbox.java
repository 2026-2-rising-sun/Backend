package com.shoppinglive.commercecore.sku.event;

import com.shoppinglive.commercecore.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.outbox.EventOutbox;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SkuSnapshotOutbox {
    private static final String TOPIC = "commerce.catalog.sku-changes.v1";
    private static final String SOURCE = "commercecore-service";
    private static final int SCHEMA_VERSION = 1;

    private final EventOutbox outbox;

    public void recordPriceChange(final Sku sku) {
        recordSkuEvent(
                "SkuPriceChanged",
                sku.getSkuId(),
                Instant.now(),
                new SkuPriceSnapshot(sku.getSkuId(), sku.getPrice(), sku.getPriceVersion()));
    }

    void recordInventorySnapshot(final Sku sku) {
        recordSkuEvent(
                "SkuInventorySnapshotChanged",
                sku.getSkuId(),
                Instant.now(),
                new SkuInventorySnapshot(
                        sku.getSkuId(), sku.getAvailable(), sku.getInventoryVersion()));
    }

    void recordRestock(final Sku sku, final ProductDisplay product) {
        final Instant restockedAt = Instant.now();
        recordSkuEvent(
                "SkuRestocked",
                sku.getSkuId(),
                restockedAt,
                new SkuRestock(
                        sku.getSkuId(),
                        sku.getProductId(),
                        sku.getSellerId(),
                        product.name(),
                        product.optionName(),
                        sku.getAvailable(),
                        restockedAt));
    }

    private <P> void recordSkuEvent(
            final String eventType, final long skuId, final Instant occurredAt, final P payload) {
        outbox.storeEvent(
                TOPIC,
                EventEnvelope.create(
                        eventType, SCHEMA_VERSION, SOURCE, "sku:" + skuId, occurredAt, payload));
    }

    private record SkuPriceSnapshot(long skuId, long price, long priceVersion) {}

    private record SkuInventorySnapshot(long skuId, int available, long inventoryVersion) {}

    private record SkuRestock(
            long skuId,
            long productId,
            UUID sellerId,
            String productName,
            String optionName,
            int available,
            Instant restockedAt) {}
}
