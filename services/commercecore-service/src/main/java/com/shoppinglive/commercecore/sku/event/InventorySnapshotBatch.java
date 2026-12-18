package com.shoppinglive.commercecore.sku.event;

import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 가용 재고가 바뀐 SKU의 최신 수량을 주기마다 모아 이벤트로 남긴다. 바뀔 때마다 보내지 않는 이유와 표시 지연은 ADR 0334에 있다. */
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
