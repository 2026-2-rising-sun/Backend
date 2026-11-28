package com.shoppinglive.commercecore.sales.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.commercecore.sales.entity.Sales;
import com.shoppinglive.commercecore.sales.entity.SalesStatus;
import com.shoppinglive.commercecore.sales.entity.SalesStock;
import com.shoppinglive.commercecore.sales.repository.SalesJpaRepository;
import com.shoppinglive.commercecore.sales.repository.SalesStockJpaRepository;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

/** 과거 판매 행의 조건부 상태 변경을 검증한다. */
@SpringBootTest
class LegacySalesStatusConcurrencyTest
        extends com.shoppinglive.commercecore.support.CommerceCoreSecurityTestSupport {

    @Autowired private SalesJpaRepository salesRepository;

    @Autowired private SalesStockJpaRepository salesStockRepository;

    @Autowired private TransactionTemplate transactionTemplate;

    private Long salesId;

    @BeforeEach
    void setUp() {
        salesStockRepository.deleteAll();
        salesRepository.deleteAll();

        Sales sales = salesRepository.save(new Sales(101L, 10_000L, SalesStatus.READY));
        salesId = sales.getId();
        // PRIVATE→ON_SALE 자동 SOLD_OUT 분기를 피하기 위해 재고 여유
        salesStockRepository.save(new SalesStock(salesId, 5, 0));
    }

    @AfterEach
    void tearDown() {
        salesStockRepository.deleteAll();
        salesRepository.deleteAll();
    }

    @DisplayName("상태 변경이 겹치면 조건부 UPDATE는 한쪽만 성공한다")
    @RepeatedTest(3)
    void allowsOneConditionalUpdateWhenTransitionsOverlap() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch bothRead = new CountDownLatch(2);
        CountDownLatch doneGate = new CountDownLatch(2);
        AtomicInteger winners = new AtomicInteger();
        AtomicInteger losers = new AtomicInteger();

        for (String target : new String[] {"ON_SALE", "PRIVATE"}) {
            executor.submit(
                    () -> {
                        try {
                            Integer updated =
                                    transactionTemplate.execute(
                                            status -> {
                                                // 두 트랜잭션이 모두 READY 를 관측한 뒤에 UPDATE 를 보내게 한다.
                                                salesRepository
                                                        .findById(salesId)
                                                        .orElseThrow()
                                                        .getStatus();
                                                bothRead.countDown();
                                                awaitQuietly(bothRead);
                                                return salesRepository.transitionStatus(
                                                        salesId,
                                                        SalesStatus.READY,
                                                        SalesStatus.valueOf(target));
                                            });
                            if (updated != null && updated > 0) {
                                winners.incrementAndGet();
                            } else {
                                losers.incrementAndGet();
                            }
                        } finally {
                            doneGate.countDown();
                        }
                    });
        }

        assertThat(doneGate.await(10, TimeUnit.SECONDS)).isTrue();
        executor.shutdownNow();

        assertThat(winners.get()).as("READY 에서 출발한 전이는 한 건만 성공").isEqualTo(1);
        assertThat(losers.get()).as("나머지는 대상 0 행으로 밀려난다").isEqualTo(1);
        assertThat(salesRepository.findById(salesId).orElseThrow().getStatus())
                .isIn(SalesStatus.ON_SALE, SalesStatus.PRIVATE);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("두 트랜잭션이 조회 대기 지점에 도달하지 못했습니다.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("조회 대기가 중단되었습니다.", e);
        }
    }
}
