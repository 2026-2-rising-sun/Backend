package com.shoppinglive.commercecore.sku.event;

import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 짧은 행 잠금이 다중 인스턴스 claim이다. Outbox 저장과 완료 표시는 함께 커밋/롤백한다. */
@Component
public class InventorySnapshotBatch {
    private final SkuRepository skus;
    private final CatalogSnapshotPublisher publisher;
    private final TransactionTemplate transactions;
    private final int batchSize;

    public InventorySnapshotBatch(
            SkuRepository skus,
            CatalogSnapshotPublisher publisher,
            PlatformTransactionManager manager,
            @Value("${commercecore.catalog.inventory-batch-size:500}") int batchSize) {
        if (batchSize < 1) throw new IllegalArgumentException("배치 크기는 양수여야 합니다.");
        this.skus = skus;
        this.publisher = publisher;
        this.transactions = new TransactionTemplate(manager);
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${commercecore.catalog.inventory-interval:60s}")
    public int publishChanged() {
        return transactions.execute(status -> publishBatch());
    }

    private int publishBatch() {
        var ids = skus.lockUnpublishedInventory(Limit.of(batchSize));
        for (long id : ids) {
            publisher.publishInventory(id);
            skus.markInventoryPublished(id);
        }
        return ids.size();
    }
}
