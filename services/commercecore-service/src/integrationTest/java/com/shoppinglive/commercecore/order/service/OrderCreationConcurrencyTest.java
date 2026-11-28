package com.shoppinglive.commercecore.order.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.commercecore.order.dto.CreateOrderCommand;
import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.exception.OrderNotAcceptableException;
import com.shoppinglive.commercecore.order.repository.OrderJpaRepository;
import com.shoppinglive.commercecore.order.repository.PaymentGroupRepository;
import com.shoppinglive.commercecore.product.dto.ProductSnapshot;
import com.shoppinglive.commercecore.product.service.InMemoryProductLookupStub;
import com.shoppinglive.commercecore.sales.entity.Sales;
import com.shoppinglive.commercecore.sales.entity.SalesStatus;
import com.shoppinglive.commercecore.sales.entity.SalesStock;
import com.shoppinglive.commercecore.sales.exception.InsufficientStockException;
import com.shoppinglive.commercecore.sales.repository.SalesJpaRepository;
import com.shoppinglive.commercecore.sales.repository.SalesStockJpaRepository;
import com.shoppinglive.commercecore.support.LegacyOrderTradeFixture;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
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

/**
 * 여러 구매자가 같은 SKU를 동시에 주문할 때, 각 트랜잭션은 SKU 행을 잠근 뒤 가용 수량을 확인하고 재고를 예약한다. 별도 트랜잭션으로 주문을 실행하고 커밋된 주문 수와
 * 예약 수량을 대조한다.
 */
@SpringBootTest
class OrderCreationConcurrencyTest
        extends com.shoppinglive.commercecore.support.CommerceCoreSecurityTestSupport {

    private static final long PRODUCT_ID = 800L;
    private static final int INITIAL_STOCK = 5;
    private static final int THREADS = 10;

    @Autowired private PaymentGroupRepository paymentGroupRepository;
    @Autowired private LegacyOrderTradeFixture legacyTrades;
    @Autowired private OrderCreationService orderCreationService;

    @Autowired private OrderJpaRepository orderRepository;

    @Autowired private SalesJpaRepository salesRepository;

    @Autowired private SalesStockJpaRepository salesStockRepository;

    @Autowired private InMemoryProductLookupStub productLookupStub;

    private Long salesId;

    @BeforeEach
    void setUp() {
        orderRepository.deleteAll();
        salesStockRepository.deleteAll();
        salesRepository.deleteAll();
        productLookupStub.clear();
        productLookupStub.register(new ProductSnapshot(PRODUCT_ID, "한정 수량 상품", null));

        Sales sales = salesRepository.save(new Sales(PRODUCT_ID, 15_000L, SalesStatus.ON_SALE));
        salesId = sales.getId();
        salesStockRepository.save(new SalesStock(salesId, INITIAL_STOCK, 0));
        legacyTrades.rebuildSkusFromSales();
    }

    @AfterEach
    void tearDown() {
        orderRepository.deleteAll();
        paymentGroupRepository.deleteAll();
        salesStockRepository.deleteAll();
        salesRepository.deleteAll();
        productLookupStub.clear();
    }

    private CreateOrderCommand command(int index) {
        return new CreateOrderCommand(
                PRODUCT_ID,
                1,
                "구매자" + index,
                "010-0000-0000",
                new java.util.UUID(0, index + 1).toString(),
                null);
    }

    /**
     * 실패한 요청은 "재고 부족" 또는 "품절" 중 하나를 받는다. 두 가지가 되는 이유: 재고를 정확히 소진시킨 주문이 판매 상태를 품절로 바꾸기 때문에, 그 뒤에 도착한
     * 요청은 재고 조건에 닿기도 전에 판매 상태에서 먼저 걸린다. 사용자에게는 둘 다 "지금 살 수 없다" 로 같다.
     */
    @DisplayName("재고 5개에 10명이 동시에 주문해도 판매 수량은 5개를 넘지 않는다")
    @RepeatedTest(3)
    void doesNotOversellWhenTenBuyersOrderFiveItems() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(THREADS);
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger rejectedCount = new AtomicInteger();
        ConcurrentLinkedQueue<Throwable> unexpected = new ConcurrentLinkedQueue<>();

        for (int i = 0; i < THREADS; i++) {
            int index = i;
            executor.submit(
                    () -> {
                        try {
                            startGate.await();
                            orderCreationService.create(command(index), null);
                            successCount.incrementAndGet();
                        } catch (InsufficientStockException | OrderNotAcceptableException e) {
                            rejectedCount.incrementAndGet();
                        } catch (Throwable t) {
                            unexpected.add(t);
                        } finally {
                            doneGate.countDown();
                        }
                    });
        }

        startGate.countDown();
        boolean finished = doneGate.await(30, TimeUnit.SECONDS);
        executor.shutdownNow();

        assertThat(finished).as("모든 스레드가 30초 안에 완료").isTrue();
        assertThat(unexpected).as("주문 불가 외의 예외는 없어야 한다: %s", unexpected).isEmpty();

        int succeeded = successCount.get();
        assertThat(succeeded + rejectedCount.get()).isEqualTo(THREADS);
        assertThat(succeeded).as("성공은 재고 수를 넘지 못한다").isLessThanOrEqualTo(INITIAL_STOCK);

        var stock = legacyTrades.findSku(salesId);
        assertThat(stock.available())
                .as("판매 가능 재고는 음수가 되지 않는다")
                .isEqualTo(INITIAL_STOCK - succeeded)
                .isGreaterThanOrEqualTo(0);
        assertThat(stock.reserved()).as("배정 수량은 성공한 주문 수와 같다").isEqualTo(succeeded);

        // "주문만 저장되고 재고는 안 줄어듦" 또는 그 반대가 없어야 한다.
        List<Order> orders = orderRepository.findAll();
        assertThat(orders).as("저장된 주문 수 = 성공 수 = 배정 수량").hasSize(succeeded);
        assertThat(orders.stream().mapToInt(Order::getQuantity).sum()).isEqualTo(stock.reserved());
    }

    /** 재고를 정확히 소진하면 품절로 표시해야 한다. 남아 있으면 공개 목록에 "판매 중" 으로 뜨는데 정작 아무도 못 사는 상태가 된다. */
    @DisplayName("가용 재고가 모두 예약되면 품절로 표시한다")
    @RepeatedTest(3)
    void reportsSoldOutWhenAllAvailableStockIsReserved() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(THREADS);
        var unexpected = new ConcurrentLinkedQueue<Throwable>();

        for (int i = 0; i < THREADS; i++) {
            int index = i;
            executor.submit(
                    () -> {
                        try {
                            startGate.await();
                            orderCreationService.create(command(index), null);
                        } catch (InsufficientStockException
                                | OrderNotAcceptableException expected) {
                            // 재고 소진 뒤의 주문 거절은 정상이다.
                        } catch (Throwable failure) {
                            unexpected.add(failure);
                        } finally {
                            doneGate.countDown();
                        }
                    });
        }

        startGate.countDown();
        try {
            assertThat(doneGate.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            executor.shutdownNow();
        }

        assertThat(unexpected).as("예상하지 못한 주문 실패").isEmpty();
        assertThat(legacyTrades.findSku(salesId).available()).isZero();
        assertThat(legacyTrades.findSku(salesId).status()).isEqualTo(SalesStatus.SOLD_OUT);
    }

    /** 같은 멱등키로 동시에 들어온 요청은 주문 한 건만 만들고 재고도 한 번만 잡아야 한다. 사용자가 버튼을 연타하거나 네트워크 재전송이 겹치는 상황이다. */
    @DisplayName("같은 멱등 키로 동시에 요청해도 주문 한 건만 생성한다")
    @RepeatedTest(3)
    void createsOneOrderForConcurrentIdempotentRequests() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(THREADS);
        ConcurrentLinkedQueue<Throwable> unexpected = new ConcurrentLinkedQueue<>();

        for (int i = 0; i < THREADS; i++) {
            executor.submit(
                    () -> {
                        try {
                            startGate.await();
                            orderCreationService.create(command(0), "same-key");
                        } catch (Throwable t) {
                            unexpected.add(t);
                        } finally {
                            doneGate.countDown();
                        }
                    });
        }

        startGate.countDown();
        assertThat(doneGate.await(30, TimeUnit.SECONDS)).isTrue();
        executor.shutdownNow();

        assertThat(unexpected).as("모든 요청이 성공해야 한다: %s", unexpected).isEmpty();
        assertThat(orderRepository.findAll()).hasSize(1);

        var stock = legacyTrades.findSku(salesId);
        assertThat(stock.reserved()).as("재고도 한 번만 잡힌다").isEqualTo(1);
        assertThat(stock.available()).isEqualTo(INITIAL_STOCK - 1);
    }
}
