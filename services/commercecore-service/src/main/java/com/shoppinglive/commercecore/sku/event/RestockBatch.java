package com.shoppinglive.commercecore.sku.event;

import com.shoppinglive.commercecore.client.catalog.CatalogClient;
import com.shoppinglive.commercecore.client.catalog.CatalogRequestFailedException;
import com.shoppinglive.commercecore.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 품절이 풀린 SKU의 재입고 이벤트를 저장한다. Catalog가 응답하지 않거나 이름이 없으면 표시를 남겨 다음 실행에서 다시 시도한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class RestockBatch {
    private static final Limit BATCH_LIMIT = Limit.of(100);

    private final SkuRepository skuRepository;
    private final CatalogClient catalogClient;
    private final SkuSnapshotOutbox snapshotOutbox;
    // Catalog 응답을 기다리는 동안 SKU를 잠그지 않도록 조회한 뒤에 트랜잭션을 시작한다.
    private final TransactionTemplate transactionTemplate;

    @Scheduled(fixedDelayString = "${commercecore.sku.restock-delay:60s}")
    public void recordPendingRestocks() {
        List<Long> skuIds = skuRepository.findRestockPendingIds(0, BATCH_LIMIT);
        while (!skuIds.isEmpty()) {
            recordRestocks(skuIds);
            // 표시가 남은 SKU가 뒤의 SKU를 막지 않도록 마지막 ID 다음부터 조회한다.
            skuIds = skuRepository.findRestockPendingIds(skuIds.getLast(), BATCH_LIMIT);
        }
    }

    private void recordRestocks(List<Long> skuIds) {
        Map<Long, ProductDisplay> productsBySkuId;
        try {
            productsBySkuId = catalogClient.findCurrentProducts(skuIds);
        } catch (CatalogRequestFailedException failure) {
            log.warn("재입고 상품 조회 실패. SKU 수={}", skuIds.size(), failure);
            return;
        }
        for (long skuId : skuIds) {
            ProductDisplay product = productsBySkuId.get(skuId);
            try {
                transactionTemplate.executeWithoutResult(status -> recordRestock(skuId, product));
            } catch (RuntimeException failure) {
                log.warn("재입고 이벤트 저장 실패. SKU ID={}", skuId, failure);
            }
        }
    }

    private void recordRestock(long skuId, ProductDisplay product) {
        Sku sku = skuRepository.findLockedBySkuId(skuId).orElseThrow();
        if (!sku.isRestockPending()) {
            return;
        }
        if (sku.getAvailable() == 0 || sku.isSaleEnded()) {
            sku.clearRestockPending();
            return;
        }
        if (product == null || product.name() == null || product.name().isBlank()) {
            log.warn("재입고 상품 이름 없음. SKU ID={}", skuId);
            return;
        }
        // 알림을 받고 들어온 고객에게 품절로 보이지 않도록 Catalog가 쓰는 재고를 먼저 보낸다.
        if (sku.isInventoryDirty()) {
            snapshotOutbox.recordInventorySnapshot(sku);
            sku.markInventoryRecorded();
        }
        snapshotOutbox.recordRestock(sku, product);
        sku.clearRestockPending();
    }
}
