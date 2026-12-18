package com.shoppinglive.commercecore.sku.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.client.catalog.CatalogClient;
import com.shoppinglive.commercecore.client.catalog.CatalogRequestFailedException;
import com.shoppinglive.commercecore.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.common.outbox.OutboxConfiguration;
import com.shoppinglive.common.outbox.OutboxMessage;
import com.shoppinglive.common.outbox.OutboxMessageRepository;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("postgres")
@SpringBootTest(
        classes = RestockBatchPostgresTest.TestConfig.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "spring.jpa.hibernate.ddl-auto=validate",
            "shoppinglive.outbox.relay.enabled=false"
        })
class RestockBatchPostgresTest {
    private static final UUID SELLER_ID = UUID.fromString("3f2a1c00-0000-4000-8000-000000000001");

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
        RestockBatch.class,
        OutboxConfiguration.class
    })
    static class TestConfig {}

    private static final String SCHEMA = "restock_" + UUID.randomUUID().toString().replace("-", "");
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

    @Autowired SkuService skus;
    @Autowired RestockBatch batch;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper objectMapper;
    @Autowired TransactionTemplate transactions;
    @MockitoBean CatalogClient catalogClient;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE sku, event_outbox");
        answerProductNames("가을 니트");
    }

    @Test
    @DisplayName(
            "[SKU-RESTOCK-01][SKU-RESTOCK-03] 가용 재고가 0에서 양수가 되면 재고 이벤트 뒤에 이름을 담은 재입고 이벤트를 한 번 남긴다")
    void recordsRestockAfterInventorySnapshot() throws Exception {
        soldOutThenAdd(701, 3);

        batch.recordPendingRestocks();
        batch.recordPendingRestocks();

        List<JsonNode> events = events(701);
        assertThat(events)
                .extracting(event -> event.get("eventType").asText())
                .containsExactly("SkuInventorySnapshotChanged", "SkuRestocked");
        assertThat(events.getLast().at("/payload/productName").asText()).isEqualTo("가을 니트");
        assertThat(events.getLast().at("/payload/available").asInt()).isEqualTo(3);
        assertThat(pending(701)).isFalse();
    }

    @Test
    @DisplayName("[SKU-RESTOCK-01] 환불이나 예약 해제로 재고가 돌아와도 재입고로 본다")
    void treatsReturnedStockAsRestock() {
        skus.registerSku(702, 72, SELLER_ID, 1000, 1);
        transactions.executeWithoutResult(status -> skus.reserveForOrder(702, 1));
        transactions.executeWithoutResult(status -> skus.release(702, 1));
        skus.registerSku(712, 72, SELLER_ID, 1000, 1);
        transactions.executeWithoutResult(
                status -> {
                    skus.reserveForOrder(712, 1);
                    skus.consume(712, 1);
                });
        transactions.executeWithoutResult(status -> skus.restock(712, 1));

        batch.recordPendingRestocks();

        assertThat(eventTypes(702)).contains("SkuRestocked");
        assertThat(eventTypes(712)).contains("SkuRestocked");
    }

    @Test
    @DisplayName("[SKU-RESTOCK-02] 배치 전에 다시 품절되거나 판매가 끝난 SKU는 이벤트 없이 표시만 지운다")
    void skipsSoldOutOrEndedSku() {
        soldOutThenAdd(703, 2);
        skus.adjustAvailableStock(703, SELLER_ID, -2);
        soldOutThenAdd(704, 2);
        skus.endSale(704, SELLER_ID);

        batch.recordPendingRestocks();

        assertThat(eventTypes(703)).isEmpty();
        assertThat(eventTypes(704)).isEmpty();
        assertThat(pending(703)).isFalse();
        assertThat(pending(704)).isFalse();
    }

    @Test
    @DisplayName("[SKU-RESTOCK-04] Catalog가 응답하지 않으면 표시를 남기고 다음 배치에서 다시 시도한다")
    void retriesWhenCatalogFails() {
        soldOutThenAdd(705, 1);
        doThrow(new CatalogRequestFailedException("timeout"))
                .when(catalogClient)
                .findCurrentProducts(anyList());

        batch.recordPendingRestocks();

        assertThat(eventTypes(705)).isEmpty();
        assertThat(pending(705)).isTrue();

        answerProductNames("가을 니트");
        batch.recordPendingRestocks();

        assertThat(eventTypes(705)).contains("SkuRestocked");
        assertThat(pending(705)).isFalse();
    }

    @Test
    @DisplayName("[SKU-RESTOCK-05] Catalog에 상품 이름이 없으면 이벤트 없이 표시를 남긴다")
    void keepsPendingWithoutProductName() {
        soldOutThenAdd(706, 1);
        answerProductNames(" ");

        batch.recordPendingRestocks();

        assertThat(eventTypes(706)).isEmpty();
        assertThat(pending(706)).isTrue();
    }

    @Test
    @DisplayName("[SKU-RESTOCK-06] 한 SKU의 저장이 실패해도 같은 배치의 다른 SKU는 처리하고 실패한 SKU는 표시를 남긴다")
    void isolatesFailedSku() {
        soldOutThenAdd(707, 1);
        soldOutThenAdd(708, 1);
        jdbc.execute(
                "ALTER TABLE event_outbox ADD CONSTRAINT reject_707 CHECK (message_key <> 'sku:707') NOT VALID");
        try {
            batch.recordPendingRestocks();
        } finally {
            jdbc.execute("ALTER TABLE event_outbox DROP CONSTRAINT reject_707");
        }

        assertThat(eventTypes(707)).isEmpty();
        assertThat(pending(707)).isTrue();
        assertThat(eventTypes(708)).contains("SkuRestocked");
        assertThat(pending(708)).isFalse();
    }

    /** 품절로 등록한 뒤 판매자가 재고를 늘린 SKU를 만든다. */
    private void soldOutThenAdd(final long skuId, final int quantity) {
        skus.registerSku(skuId, 72, SELLER_ID, 1000, 0);
        skus.adjustAvailableStock(skuId, SELLER_ID, quantity);
    }

    private void answerProductNames(final String name) {
        doAnswer(
                        invocation -> {
                            List<Long> skuIds = invocation.getArgument(0);
                            return skuIds.stream()
                                    .collect(
                                            Collectors.toMap(
                                                    Function.identity(),
                                                    skuId ->
                                                            new ProductDisplay(
                                                                    skuId, 1, name, null, true,
                                                                    List.of(), null, null)));
                        })
                .when(catalogClient)
                .findCurrentProducts(anyList());
    }

    private boolean pending(final long skuId) {
        return jdbc.queryForObject(
                "SELECT restock_pending FROM sku WHERE sku_id=?", Boolean.class, skuId);
    }

    private List<String> eventTypes(final long skuId) {
        return jdbc.queryForList(
                "SELECT event_type FROM event_outbox WHERE message_key=? ORDER BY id",
                String.class,
                "sku:" + skuId);
    }

    private List<JsonNode> events(final long skuId) throws Exception {
        List<JsonNode> events = new ArrayList<>();
        for (String payload :
                jdbc.queryForList(
                        "SELECT payload FROM event_outbox WHERE message_key=? ORDER BY id",
                        String.class,
                        "sku:" + skuId)) {
            events.add(objectMapper.readTree(payload));
        }
        return events;
    }
}
