package com.shoppinglive.catalog.product.service;

import com.shoppinglive.catalog.client.commercecore.CoreSkuClient;
import com.shoppinglive.catalog.client.commercecore.CoreSkuRequestException;
import com.shoppinglive.catalog.product.entity.ManagedProduct;
import com.shoppinglive.catalog.product.repository.ManagedProductRepository;
import com.shoppinglive.catalog.product.repository.ManagedProductRepository.PendingSku;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 아직 반영하지 못한 SKU를 Core에 등록하고, 삭제한 상품의 SKU는 판매를 끝낸다. 등록·삭제 직후 한 번 실행하고 남은 것은 주기 작업이 이어서 처리한다. Core를
 * 호출하는 동안에는 DB 트랜잭션을 열지 않는다.
 */
@Component
public class CoreSkuSync {
    private static final Logger log = LoggerFactory.getLogger(CoreSkuSync.class);
    private static final int BATCH_SIZE = 100;
    private static final Duration REQUEST_TIME_LIMIT = Duration.ofSeconds(5);

    /** Catalog의 주기 작업은 스레드 하나를 같이 쓴다. 색인과 조회수 저장이 오래 밀리지 않게 나머지는 다음 회차로 넘긴다. */
    private static final Duration SCHEDULED_TIME_LIMIT = Duration.ofSeconds(10);

    private final ManagedProductRepository products;
    private final CoreSkuClient core;
    private final TransactionTemplate transactions;
    private final LockingTaskExecutor locks;

    public CoreSkuSync(
            ManagedProductRepository products,
            CoreSkuClient core,
            PlatformTransactionManager transactionManager,
            DataSource dataSource) {
        this.products = products;
        this.core = core;
        this.transactions = new TransactionTemplate(transactionManager);
        this.locks =
                new DefaultLockingTaskExecutor(
                        new JdbcTemplateLockProvider(
                                JdbcTemplateLockProvider.Configuration.builder()
                                        .withJdbcTemplate(new JdbcTemplate(dataSource))
                                        .usingDbTime()
                                        .build()));
    }

    /** 실패해도 예외를 던지지 않는다. 이미 저장한 상품은 주기 작업이 이어서 처리한다. */
    public void syncProduct(long productId) {
        try {
            syncPendingSkus(productId, REQUEST_TIME_LIMIT);
        } catch (RuntimeException failure) {
            log.warn("Core SKU 반영을 주기 작업으로 넘김: 상품={}", productId, failure);
        }
    }

    @Scheduled(
            initialDelayString = "${catalog.core-sku-sync.initial-delay:30s}",
            fixedDelayString = "${catalog.core-sku-sync.interval:1m}")
    public void syncAll() {
        locks.executeWithLock(
                (Runnable) () -> syncPendingSkus(null, SCHEDULED_TIME_LIMIT),
                new LockConfiguration(
                        Instant.now(),
                        "catalog-core-sku-sync",
                        Duration.ofMinutes(1),
                        Duration.ZERO));
    }

    private void syncPendingSkus(Long productId, Duration timeLimit) {
        long startedAt = System.nanoTime();
        long lastSkuId = 0;
        while (true) {
            List<PendingSku> skus = products.findPendingSkus(productId, lastSkuId, BATCH_SIZE);
            if (skus.isEmpty()) return;
            for (PendingSku sku : skus) {
                if (System.nanoTime() - startedAt > timeLimit.toNanos()) return;
                if (!sync(sku)) return;
                lastSkuId = sku.skuId();
            }
        }
    }

    /**
     * @return Core에 연결할 수 없어 나머지 SKU도 멈춰야 하면 false
     */
    private boolean sync(PendingSku sku) {
        try {
            // 삭제한 상품도 등록을 먼저 보낸다. 등록 전에 판매를 끝내려다 실패하면, 늦게 도착한 등록이 삭제한 상품을 다시 팔게 만든다.
            core.register(
                    sku.skuId(), sku.productId(), sku.sellerId(), sku.price(), sku.available());
            if (sku.productDeleted()) core.endSale(sku.skuId(), sku.sellerId());
        } catch (CoreSkuRequestException failure) {
            switch (failure.reason()) {
                case UNAVAILABLE -> {
                    log.warn("Core에 연결할 수 없어 SKU 반영을 멈춤: SKU={}", sku.skuId(), failure);
                    return false;
                }
                case SERVER_ERROR ->
                        log.warn("Core 오류로 SKU를 다음에 다시 반영: SKU={}", sku.skuId(), failure);
                case REJECTED -> log.error("Core가 SKU를 거절함, 확인 필요: SKU={}", sku.skuId(), failure);
            }
            return true;
        }
        transactions.executeWithoutResult(status -> complete(sku));
        return true;
    }

    /** 호출하는 사이 상품이 삭제됐으면 판매 종료가 남아 있으므로 완료로 표시하지 않는다. */
    private void complete(PendingSku sku) {
        ManagedProduct product = products.lock(sku.productId()).orElseThrow();
        if (product.deleted() == sku.productDeleted()) products.markSynced(product, sku.skuId());
    }
}
