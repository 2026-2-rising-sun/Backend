package com.shoppinglive.commercecore.sku.event;

import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class InventorySnapshotBatch {
    private static final int BATCH_SIZE = 500;

    private final SkuRepository skuRepository;
    private final SkuSnapshotOutbox snapshotOutbox;

    @Scheduled(fixedDelayString = "${commercecore.sku.inventory-snapshot-delay:60s}")
    @Transactional
    public void recordPendingSnapshots() {
        for (final Sku sku : skuRepository.findInventoryChangesForUpdate(BATCH_SIZE)) {
            snapshotOutbox.recordInventorySnapshot(sku);
            sku.markInventoryRecorded();
        }
    }
}
