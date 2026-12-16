package com.shoppinglive.commercecore.sku.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.sku.dto.SellerSkuView;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.event.InventorySnapshotBatch;
import com.shoppinglive.commercecore.sku.event.SkuSnapshotOutbox;
import com.shoppinglive.commercecore.sku.exception.InsufficientSkuStockException;
import com.shoppinglive.commercecore.sku.exception.InvalidSkuUpdateException;
import com.shoppinglive.commercecore.sku.exception.SkuNotFoundException;
import com.shoppinglive.commercecore.sku.exception.SkuOwnershipConflictException;
import com.shoppinglive.commercecore.sku.exception.SkuSaleEndedException;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.common.outbox.OutboxConfiguration;
import com.shoppinglive.common.outbox.OutboxMessage;
import com.shoppinglive.common.outbox.OutboxMessageRepository;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.*;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("postgres")
@SpringBootTest(
        classes = SkuInitializationPostgresTest.TestConfig.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "spring.jpa.hibernate.ddl-auto=validate",
            "shoppinglive.outbox.relay.enabled=false"
        })
class SkuInitializationPostgresTest {
    private static final UUID SELLER_ID = UUID.fromString("3f2a1c00-0000-4000-8000-000000000001");
    private static final UUID OTHER_SELLER_ID =
            UUID.fromString("3f2a1c00-0000-4000-8000-000000000002");

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
        DataSourceAutoConfiguration.class,
        JdbcTemplateAutoConfiguration.class,
        HibernateJpaAutoConfiguration.class,
        TransactionAutoConfiguration.class,
        JacksonAutoConfiguration.class,
        KafkaAutoConfiguration.class,
        FlywayAutoConfiguration.class
    })
    @EntityScan(basePackageClasses = {Sku.class, OutboxMessage.class})
    @EnableJpaRepositories(
            basePackageClasses = {SkuRepository.class, OutboxMessageRepository.class})
    @Import({
        SkuService.class,
        SkuSnapshotOutbox.class,
        InventorySnapshotBatch.class,
        OutboxConfiguration.class
    })
    static class TestConfig {}

    private static final String SCHEMA =
            "sku_init_" + UUID.randomUUID().toString().replace("-", "");
    private static final String URL = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
    private static final String USER = System.getenv("COMMERCECORE_TEST_POSTGRES_USER");
    private static final String PASSWORD = System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD");

    @DynamicPropertySource
    static void database(final DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> URL);
        properties.add("spring.datasource.username", () -> USER);
        properties.add("spring.datasource.password", () -> PASSWORD);
        properties.add("spring.datasource.hikari.schema", () -> SCHEMA);
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @AfterAll
    static void removeTestSchema() throws Exception {
        try (final Connection connection = DriverManager.getConnection(URL, USER, PASSWORD);
                final Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Autowired SkuService service;
    @Autowired SkuRepository repository;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired InventorySnapshotBatch inventorySnapshotBatch;
    @Autowired ObjectMapper objectMapper;

    @Test
    @DisplayName("실제로 바뀐 가격만 Outbox에 기록하고 SKU 변경과 함께 롤백한다")
    void recordsPriceChangesInSameTransaction() throws Exception {
        service.registerSku(515, 72, SELLER_ID, 1000, 10);
        service.changePrice(515, SELLER_ID, 1200);
        service.changePrice(515, SELLER_ID, 1200);
        transactions.executeWithoutResult(
                status -> {
                    service.changePrice(515, SELLER_ID, 1300);
                    status.setRollbackOnly();
                });

        final List<String> messages = findSnapshots(515);
        assertThat(messages).hasSize(1);
        final JsonNode event = objectMapper.readTree(messages.getFirst());
        assertThat(event.path("aggregateId").asText()).isEqualTo("sku:515");
        assertThat(event.path("eventType").asText()).isEqualTo("SkuPriceChanged");
        assertThat(event.path("payload").path("skuId").asLong()).isEqualTo(515);
        assertThat(event.path("payload").path("price").asLong()).isEqualTo(1200);
        assertThat(event.path("payload").path("priceVersion").asLong()).isEqualTo(1);
        assertThat(service.getSellerSku(515, SELLER_ID).price()).isEqualTo(1200);
    }

    @Test
    @DisplayName("재고 배치는 최신 가용 수량을 한 건만 기록하고 롤백한 기록을 재시도한다")
    void recordsLatestAvailableStock() throws Exception {
        service.registerSku(516, 72, SELLER_ID, 1000, 10);
        transactions.executeWithoutResult(
                status -> {
                    service.reserveForOrder(516, 3);
                    service.consume(516, 3);
                });
        service.adjustAvailableStock(516, SELLER_ID, 2);
        assertThat(findSnapshots(516)).isEmpty();

        transactions.executeWithoutResult(
                status -> {
                    inventorySnapshotBatch.recordPendingSnapshots();
                    status.setRollbackOnly();
                });
        assertThat(findSnapshots(516)).isEmpty();

        inventorySnapshotBatch.recordPendingSnapshots();
        inventorySnapshotBatch.recordPendingSnapshots();

        final List<String> messages = findSnapshots(516);
        assertThat(messages).hasSize(1);
        final JsonNode event = objectMapper.readTree(messages.getFirst());
        assertThat(event.path("aggregateId").asText()).isEqualTo("sku:516");
        assertThat(event.path("eventType").asText()).isEqualTo("SkuInventorySnapshotChanged");
        assertThat(event.path("payload").path("skuId").asLong()).isEqualTo(516);
        assertThat(event.path("payload").path("available").asInt()).isEqualTo(9);
        assertThat(event.path("payload").path("inventoryVersion").asLong()).isEqualTo(2);
    }

    private List<String> findSnapshots(final long skuId) {
        return jdbc.queryForList(
                "SELECT payload FROM event_outbox WHERE message_key = ? ORDER BY id",
                String.class,
                "sku:" + skuId);
    }

    @Test
    @DisplayName("최초 초기화 값을 커밋하고 새 조회에서 Catalog ID와 거래 값을 복원한다")
    void persistsAndReloads() {
        assertThat(service.registerSku(501, 71, SELLER_ID, 12000, 10)).isTrue();

        final Sku stored = repository.findById(501L).orElseThrow();
        assertThat(stored.getSkuId()).isEqualTo(501);
        assertThat(stored.getProductId()).isEqualTo(71);
        assertThat(stored.getSellerId()).isEqualTo(SELLER_ID);
        assertThat(stored.getPrice()).isEqualTo(12000);
        assertThat(stored.getAvailable()).isEqualTo(10);
        assertThat(stored.getReserved()).isZero();
        assertThat(stored.isSaleEnded()).isFalse();
        assertThat(stored.getCreatedAt()).isNotNull().isEqualTo(stored.getUpdatedAt());
    }

    @Test
    @DisplayName("거래 이후 초기화 재요청은 최초 시각과 현재 가격·재고·종료 상태를 보존한다")
    void preservesExistingState() {
        service.registerSku(502, 71, SELLER_ID, 1000, 10);
        final Sku initial = repository.findById(502L).orElseThrow();
        jdbc.update(
                "UPDATE sku SET available=7, price=2000, is_sale_ended=true, updated_at=now() WHERE sku_id=502");
        final Sku changed = repository.findById(502L).orElseThrow();

        assertThat(service.registerSku(502, 71, SELLER_ID, 1000, 10)).isFalse();

        final Sku stored = repository.findById(502L).orElseThrow();
        assertThat(stored.getCreatedAt()).isEqualTo(initial.getCreatedAt());
        assertThat(stored.getUpdatedAt()).isEqualTo(changed.getUpdatedAt());
        assertThat(stored.getPrice()).isEqualTo(2000);
        assertThat(stored.getAvailable()).isEqualTo(7);
        assertThat(stored.isSaleEnded()).isTrue();
    }

    @Test
    @DisplayName("기존 SKU에 다른 상품이나 판매자를 지정하면 충돌하고 원래 소속이 유지된다")
    void rejectsConflictingOwnership() {
        service.registerSku(503, 72, SELLER_ID, 1000, 10);

        assertThatThrownBy(() -> service.registerSku(503, 73, SELLER_ID, 1000, 10))
                .isInstanceOf(SkuOwnershipConflictException.class);
        assertThatThrownBy(() -> service.registerSku(503, 72, OTHER_SELLER_ID, 1000, 10))
                .isInstanceOf(SkuOwnershipConflictException.class);
        final Sku stored = repository.findById(503L).orElseThrow();
        assertThat(stored.getProductId()).isEqualTo(72);
        assertThat(stored.getSellerId()).isEqualTo(SELLER_ID);
    }

    @Test
    @DisplayName("두 트랜잭션에서 같은 SKU를 동시에 초기화하면 한 행만 최초 생성한다")
    void insertsOnceUnderConcurrency() throws Exception {
        final CyclicBarrier start = new CyclicBarrier(2);
        final Callable<Boolean> registerSku =
                () -> {
                    start.await(10, TimeUnit.SECONDS);
                    return service.registerSku(504, 72, SELLER_ID, 1000, 10);
                };

        try (final ExecutorService pool = Executors.newFixedThreadPool(2)) {
            final Future<Boolean> first = pool.submit(registerSku);
            final Future<Boolean> second = pool.submit(registerSku);
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sku WHERE sku_id=504", Long.class))
                .isOne();
    }

    @Test
    @DisplayName("판매자는 가격과 가용 재고를 조정하고 예약 재고를 유지한 채 판매를 종료한다")
    void managesSellerSku() {
        service.registerSku(505, 72, SELLER_ID, 1000, 10);
        jdbc.update("UPDATE sku SET reserved = 2 WHERE sku_id = 505");
        final Sku before = repository.findById(505L).orElseThrow();

        service.changePrice(505, SELLER_ID, 2000);
        service.adjustAvailableStock(505, SELLER_ID, 3);
        service.adjustAvailableStock(505, SELLER_ID, -4);
        service.endSale(505, SELLER_ID);

        assertThat(service.getSellerSku(505, SELLER_ID))
                .isEqualTo(new SellerSkuView(505, 72, 2000, 9, 2, true));
        final Sku ended = repository.findById(505L).orElseThrow();
        assertThat(ended.getCreatedAt()).isEqualTo(before.getCreatedAt());
        assertThat(ended.getUpdatedAt()).isAfter(before.getUpdatedAt());

        service.endSale(505, SELLER_ID);
        assertThat(repository.findById(505L).orElseThrow().getUpdatedAt())
                .isEqualTo(ended.getUpdatedAt());
    }

    @Test
    @DisplayName("다른 판매자는 SKU를 조회하거나 변경할 수 없고 없는 SKU는 조회할 수 없다")
    void rejectsUnownedOrMissingSku() {
        service.registerSku(506, 72, SELLER_ID, 1000, 10);

        assertThatThrownBy(() -> service.getSellerSku(506, OTHER_SELLER_ID))
                .isInstanceOf(SkuOwnershipConflictException.class);
        assertThatThrownBy(() -> service.changePrice(506, OTHER_SELLER_ID, 2000))
                .isInstanceOf(SkuOwnershipConflictException.class);
        assertThatThrownBy(() -> service.adjustAvailableStock(506, OTHER_SELLER_ID, -2))
                .isInstanceOf(SkuOwnershipConflictException.class);
        assertThatThrownBy(() -> service.endSale(506, OTHER_SELLER_ID))
                .isInstanceOf(SkuOwnershipConflictException.class);
        assertThatThrownBy(() -> service.getSellerSku(999, SELLER_ID))
                .isInstanceOf(SkuNotFoundException.class);
        assertThat(service.getSellerSku(506, SELLER_ID))
                .isEqualTo(new SellerSkuView(506, 72, 1000, 10, 0, false));
    }

    @Test
    @DisplayName("잘못된 가격과 가용 재고 범위를 벗어나는 조정은 저장하지 않는다")
    void rejectsInvalidPriceAndStock() {
        service.registerSku(507, 72, SELLER_ID, 1000, 10);

        assertThatThrownBy(() -> service.changePrice(507, SELLER_ID, 0))
                .isInstanceOf(InvalidSkuUpdateException.class);
        assertThatThrownBy(() -> service.adjustAvailableStock(507, SELLER_ID, -11))
                .isInstanceOf(InvalidSkuUpdateException.class);
        assertThatThrownBy(() -> service.adjustAvailableStock(507, SELLER_ID, Integer.MAX_VALUE))
                .isInstanceOf(InvalidSkuUpdateException.class);
        assertThat(service.getSellerSku(507, SELLER_ID))
                .isEqualTo(new SellerSkuView(507, 72, 1000, 10, 0, false));

        service.adjustAvailableStock(507, SELLER_ID, -10);
        assertThat(service.getSellerSku(507, SELLER_ID).available()).isZero();
    }

    @Test
    @DisplayName("두 재고 조정 요청의 증감 수량이 모두 저장된다")
    void appliesBothConcurrentStockAdjustments() throws Exception {
        service.registerSku(508, 72, SELLER_ID, 1000, 10);
        final CyclicBarrier start = new CyclicBarrier(2);

        try (final ExecutorService pool = Executors.newFixedThreadPool(2)) {
            final Future<?> increase =
                    pool.submit(
                            () -> {
                                start.await(10, TimeUnit.SECONDS);
                                service.adjustAvailableStock(508, SELLER_ID, 5);
                                return null;
                            });
            final Future<?> decrease =
                    pool.submit(
                            () -> {
                                start.await(10, TimeUnit.SECONDS);
                                service.adjustAvailableStock(508, SELLER_ID, -3);
                                return null;
                            });
            increase.get(15, TimeUnit.SECONDS);
            decrease.get(15, TimeUnit.SECONDS);
        }

        assertThat(service.getSellerSku(508, SELLER_ID).available()).isEqualTo(12);
    }

    @Test
    @DisplayName("예약 후 결제를 확정하면 예약만 차감하고 환불 재입고는 가용 재고에 더한다")
    void reservesConsumesAndRestocks() {
        service.registerSku(509, 72, SELLER_ID, 1000, 10);

        transactions.executeWithoutResult(status -> service.reserveForOrder(509, 3));
        assertThat(service.getSellerSku(509, SELLER_ID))
                .isEqualTo(new SellerSkuView(509, 72, 1000, 7, 3, false));

        service.endSale(509, SELLER_ID);
        transactions.executeWithoutResult(status -> service.consume(509, 3));
        assertThat(service.getSellerSku(509, SELLER_ID))
                .isEqualTo(new SellerSkuView(509, 72, 1000, 7, 0, true));

        transactions.executeWithoutResult(status -> service.restock(509, 2));
        assertThat(service.getSellerSku(509, SELLER_ID))
                .isEqualTo(new SellerSkuView(509, 72, 1000, 9, 0, true));
    }

    @Test
    @DisplayName("판매 종료 후 신규 예약을 거절하고 기존 예약은 해제한다")
    void releasesExistingReservationAfterSaleEnds() {
        service.registerSku(510, 72, SELLER_ID, 1000, 10);
        transactions.executeWithoutResult(status -> service.reserveForOrder(510, 3));
        service.endSale(510, SELLER_ID);

        assertThatThrownBy(
                        () ->
                                transactions.executeWithoutResult(
                                        status -> service.reserveForOrder(510, 1)))
                .isInstanceOf(SkuSaleEndedException.class);
        transactions.executeWithoutResult(status -> service.release(510, 3));

        assertThat(service.getSellerSku(510, SELLER_ID))
                .isEqualTo(new SellerSkuView(510, 72, 1000, 10, 0, true));
    }

    @Test
    @DisplayName("재고 처리는 호출자 트랜잭션에 참여하고 호출자가 롤백하면 예약도 되돌아간다")
    void joinsAndRollsBackWithCaller() {
        service.registerSku(511, 72, SELLER_ID, 1000, 10);
        assertThatThrownBy(() -> service.reserveForOrder(511, 3))
                .isInstanceOf(IllegalTransactionStateException.class);

        transactions.executeWithoutResult(
                status -> {
                    service.reserveForOrder(511, 3);
                    repository.flush();
                    status.setRollbackOnly();
                });

        assertThat(service.getSellerSku(511, SELLER_ID))
                .isEqualTo(new SellerSkuView(511, 72, 1000, 10, 0, false));
    }

    @Test
    @DisplayName("양수가 아닌 수량과 가용·예약 재고를 초과하는 요청은 재고를 변경하지 않는다")
    void rejectsInvalidInventoryTransitions() {
        service.registerSku(512, 72, SELLER_ID, 1000, 10);
        transactions.executeWithoutResult(status -> service.reserveForOrder(512, 3));

        assertThatThrownBy(
                        () ->
                                transactions.executeWithoutResult(
                                        status -> service.reserveForOrder(512, 0)))
                .isInstanceOf(InvalidSkuUpdateException.class);
        assertThatThrownBy(
                        () ->
                                transactions.executeWithoutResult(
                                        status -> service.reserveForOrder(512, 8)))
                .isInstanceOf(InsufficientSkuStockException.class);
        assertThatThrownBy(
                        () -> transactions.executeWithoutResult(status -> service.consume(512, 4)))
                .isInstanceOf(InvalidSkuUpdateException.class);
        assertThatThrownBy(
                        () -> transactions.executeWithoutResult(status -> service.release(512, 4)))
                .isInstanceOf(InvalidSkuUpdateException.class);
        assertThatThrownBy(
                        () -> transactions.executeWithoutResult(status -> service.restock(512, -1)))
                .isInstanceOf(InvalidSkuUpdateException.class);
        assertThat(service.getSellerSku(512, SELLER_ID))
                .isEqualTo(new SellerSkuView(512, 72, 1000, 7, 3, false));
    }

    @Test
    @DisplayName("판매자 증량과 재입고는 기존 예약을 해제할 수 있는 재고 범위를 보존한다")
    void keepsCapacityForReleasingReservations() {
        service.registerSku(513, 72, SELLER_ID, 1000, Integer.MAX_VALUE);
        transactions.executeWithoutResult(status -> service.reserveForOrder(513, 3));

        assertThatThrownBy(() -> service.adjustAvailableStock(513, SELLER_ID, 1))
                .isInstanceOf(InvalidSkuUpdateException.class);
        assertThatThrownBy(
                        () -> transactions.executeWithoutResult(status -> service.restock(513, 1)))
                .isInstanceOf(InvalidSkuUpdateException.class);

        transactions.executeWithoutResult(status -> service.release(513, 3));
        assertThat(service.getSellerSku(513, SELLER_ID))
                .isEqualTo(new SellerSkuView(513, 72, 1000, Integer.MAX_VALUE, 0, false));
    }

    @Test
    @DisplayName("가용 재고 10개에 두 주문이 각각 6개를 동시에 예약하면 한 건만 성공한다")
    void rejectsOversellingUnderConcurrentReservations() throws Exception {
        service.registerSku(514, 72, SELLER_ID, 1000, 10);
        final CyclicBarrier start = new CyclicBarrier(2);
        final Callable<Boolean> reserve =
                () -> {
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        transactions.executeWithoutResult(
                                status -> service.reserveForOrder(514, 6));
                        return true;
                    } catch (InsufficientSkuStockException exception) {
                        return false;
                    }
                };

        try (final ExecutorService pool = Executors.newFixedThreadPool(2)) {
            final Future<Boolean> first = pool.submit(reserve);
            final Future<Boolean> second = pool.submit(reserve);
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(service.getSellerSku(514, SELLER_ID))
                .isEqualTo(new SellerSkuView(514, 72, 1000, 4, 6, false));
    }
}
