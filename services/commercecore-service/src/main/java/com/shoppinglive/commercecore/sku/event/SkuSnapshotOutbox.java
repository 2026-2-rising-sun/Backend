package com.shoppinglive.commercecore.sku.event;

import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.outbox.EventOutbox;
import java.time.Instant;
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
                new SkuPriceSnapshot(sku.getSkuId(), sku.getPrice(), sku.getPriceVersion()));
    }

    void recordInventorySnapshot(final Sku sku) {
        recordSkuEvent(
                "SkuInventorySnapshotChanged",
                sku.getSkuId(),
                new SkuInventorySnapshot(
                        sku.getSkuId(), sku.getAvailable(), sku.getInventoryVersion()));
    }

    private <P> void recordSkuEvent(final String eventType, final long skuId, final P payload) {
        outbox.storeEvent(
                TOPIC,
                EventEnvelope.create(
                        eventType, SCHEMA_VERSION, SOURCE, "sku:" + skuId, Instant.now(), payload));
    }

    private record SkuPriceSnapshot(long skuId, long price, long priceVersion) {}

    private record SkuInventorySnapshot(long skuId, int available, long inventoryVersion) {}
}
