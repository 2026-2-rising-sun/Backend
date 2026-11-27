package com.shoppinglive.commercecore.sku.event;

import com.shoppinglive.commercecore.sales.event.SalesInfoEventContract;
import com.shoppinglive.commercecore.sales.event.SalesInfoEventType;
import com.shoppinglive.commercecore.sales.event.SalesInfoSnapshot;
import com.shoppinglive.commercecore.sales.event.SalesInfoStatus;
import com.shoppinglive.commercecore.sales.exception.SalesNotFoundException;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.common.outbox.EventOutbox;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** SKU의 최종 표시 스냅샷과 업무 변경을 같은 트랜잭션에 기록한다. */
@Component
public class SkuEventTracker {
    private final EntityManager entities;
    private final EventOutbox outbox;
    private final CatalogSnapshotPublisher catalog;

    public SkuEventTracker(
            EntityManager entities, EventOutbox outbox, CatalogSnapshotPublisher catalog) {
        this.entities = entities;
        this.catalog = catalog;
        this.outbox = outbox;
    }

    public Sku watch(long skuId) {
        Pending pending = pending();
        Sku sku = entities.find(Sku.class, skuId, LockModeType.PESSIMISTIC_WRITE);
        if (sku == null) {
            throw new SalesNotFoundException("SKU를 찾을 수 없습니다: skuId=" + skuId);
        }
        if (!pending.before.containsKey(skuId)) {
            pending.before.put(skuId, snapshot(sku));
        }
        return sku;
    }

    public void metadataChanged(long id) {
        pending().metadataChanges.merge(id, 1L, Long::sum);
    }

    public void registered(long skuId) {
        pending().before.put(skuId, null);
    }

    private Pending pending() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("SKU 변경에는 쓰기 가능한 활성 트랜잭션이 필요합니다.");
        }
        for (TransactionSynchronization synchronization :
                TransactionSynchronizationManager.getSynchronizations()) {
            if (synchronization instanceof Pending pending && pending.owner() == this)
                return pending;
        }
        Pending pending = new Pending();
        TransactionSynchronizationManager.registerSynchronization(pending);
        return pending;
    }

    private SalesInfoSnapshot snapshot(Sku sku) {
        SalesInfoStatus status = SalesInfoStatus.valueOf(sku.getSaleStatus().name());
        if (status == SalesInfoStatus.ON_SALE && sku.getAvailable() == 0) {
            status = SalesInfoStatus.SOLD_OUT;
        }
        return new SalesInfoSnapshot(
                sku.getSkuId(),
                sku.getProductId(),
                sku.getSnapshotVersion(),
                sku.getPrice(),
                status,
                sku.getAvailable(),
                "KRW",
                sku.getProductNameSnapshot());
    }

    private final class Pending implements TransactionSynchronization {
        private final Map<Long, SalesInfoSnapshot> before = new LinkedHashMap<>();
        private final Map<Long, Long> metadataChanges = new LinkedHashMap<>();

        private SkuEventTracker owner() {
            return SkuEventTracker.this;
        }

        @Override
        public void beforeCommit(boolean readOnly) {
            // 같은 트랜잭션의 스냅샷 조회가 엔티티의 최종 변경을 읽도록 한다.
            entities.flush();
            before.forEach(
                    (id, initial) ->
                            publishChanges(id, initial, metadataChanges.getOrDefault(id, 0L)));
        }
    }

    private void publishChanges(long id, SalesInfoSnapshot initial, long metadataChanges) {
        Sku sku = entities.find(Sku.class, id);
        SalesInfoSnapshot current = snapshot(sku);
        if (initial == null || metadataChanges > 0)
            catalog.publishMetadataChange(id, metadataChanges);
        List<SalesInfoEventType> types = new ArrayList<>();
        if (initial == null) types.add(SalesInfoEventType.SalesRegistered);
        else {
            if (initial.price() != current.price()) types.add(SalesInfoEventType.PriceChanged);
            if (initial.status() != current.status())
                types.add(SalesInfoEventType.SalesStatusChanged);
        }
        if (types.isEmpty() && initial.available() == current.available()) return;
        if (initial != null) {
            sku.advanceSnapshotVersion();
            current = snapshot(sku);
        }
        Instant occurredAt = Instant.now();
        for (SalesInfoEventType type : types) {
            outbox.append(
                    SalesInfoEventContract.TOPIC_NAME,
                    SalesInfoEventContract.create(type, occurredAt, current));
        }
    }
}
