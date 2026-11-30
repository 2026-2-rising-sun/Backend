package com.shoppinglive.commercecore.sku.event;

import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.common.events.EventEnvelope;
import com.shoppinglive.common.outbox.EventOutbox;
import jakarta.persistence.NoResultException;
import java.time.Instant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 현재 revision과 영속 시각으로 재처리 가능한 전체 스냅샷을 저장한다. 호출자는 SKU 잠금을 보유한다. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class CatalogSnapshotPublisher {
    public static final String TOPIC = "commerce.catalog.snapshots.v1";
    private final SkuRepository skuRepository;
    private final EventOutbox outbox;

    public CatalogSnapshotPublisher(SkuRepository skuRepository, EventOutbox outbox) {
        this.skuRepository = skuRepository;
        this.outbox = outbox;
    }

    public void publishMetadataChange(long skuId, long changes) {
        skuRepository.captureMetadataRevision(skuId, changes);
        publishMetadata(skuId);
    }

    public void publishMetadata(long skuId) {
        append(
                "SkuSnapshotChanged",
                skuId,
                skuRepository.metadataSnapshot(skuId).orElseThrow(NoResultException::new));
    }

    public void publishInventory(long skuId) {
        append(
                "InventorySnapshotChanged",
                skuId,
                skuRepository.inventorySnapshot(skuId).orElseThrow(NoResultException::new));
    }

    private void append(String type, long skuId, Object payload) {
        outbox.append(
                TOPIC,
                EventEnvelope.create(
                        type, 1, "commercecore-service", "sku:" + skuId, Instant.now(), payload));
    }
}
