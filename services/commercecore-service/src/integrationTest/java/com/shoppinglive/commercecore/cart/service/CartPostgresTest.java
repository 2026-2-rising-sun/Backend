package com.shoppinglive.commercecore.cart.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shoppinglive.commercecore.cart.dto.CartItemView;
import com.shoppinglive.commercecore.cart.entity.CartItem;
import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.exception.DuplicateCartItemException;
import com.shoppinglive.commercecore.cart.repository.CartItemRepository;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.event.SkuSnapshotOutbox;
import com.shoppinglive.commercecore.sku.exception.SkuNotFoundException;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("postgres")
@SpringBootTest(
        classes = CartPostgresTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.jpa.hibernate.ddl-auto=validate")
class CartPostgresTest {
    private static final UUID SELLER_ID = UUID.fromString("3f2a1c00-0000-4000-8000-000000000001");

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
        org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration.class,
        DataSourceAutoConfiguration.class,
        HibernateJpaAutoConfiguration.class,
        TransactionAutoConfiguration.class
    })
    @EntityScan(basePackageClasses = {CartItem.class, Sku.class})
    @EnableJpaRepositories(basePackageClasses = {CartItemRepository.class, SkuRepository.class})
    @Import({CartService.class, SkuService.class})
    static class Config {}

    static final String schema = "cart_test_" + UUID.randomUUID().toString().replace("-", "");
    static final String url = System.getenv("COMMERCECORE_TEST_POSTGRES_URL");
    static final String user = System.getenv("COMMERCECORE_TEST_POSTGRES_USER");
    static final String password = System.getenv("COMMERCECORE_TEST_POSTGRES_PASSWORD");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) throws Exception {
        properties.add("spring.flyway.schemas", () -> schema);
        properties.add("spring.flyway.default-schema", () -> schema);
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> user);
        properties.add("spring.datasource.password", () -> password);
        properties.add("spring.datasource.hikari.schema", () -> schema);
    }

    @AfterAll
    static void cleanup() throws Exception {
        try (Connection connection = DriverManager.getConnection(url, user, password);
                Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @MockitoBean SkuSnapshotOutbox skuOutbox;
    @Autowired CartService cartService;
    @Autowired SkuRepository skuRepository;
    @Autowired TransactionTemplate transactions;

    final UUID memberId = UUID.randomUUID();

    void register(long skuId) {
        skuRepository.saveAndFlush(Sku.create(skuId, 100, SELLER_ID, 500, 10));
    }

    @Test
    @DisplayName("SKU를 담으면 본인 목록만 바뀌고 재고는 그대로다")
    void addsWithoutReservation() {
        register(11);
        CartItemView item = cartService.addItem(memberId, 11, 2);
        assertThat(cartService.listItems(memberId)).containsExactly(item);
        assertThat(cartService.listItems(UUID.randomUUID())).isEmpty();
        Sku sku = skuRepository.findById(11L).orElseThrow();
        assertThat(sku.getAvailable()).isEqualTo(10);
        assertThat(sku.getReserved()).isZero();
        assertThatThrownBy(() -> cartService.addItem(memberId, 999, 1))
                .isInstanceOf(SkuNotFoundException.class);
        assertThatThrownBy(() -> cartService.addItem(memberId, 11, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("동시에 동일 SKU를 담으면 한 요청만 성공하고 중복 오류를 반환한다")
    void rejectsConcurrentDuplicate() throws Exception {
        register(12);
        CyclicBarrier start = new CyclicBarrier(2);
        Callable<Boolean> add =
                () -> {
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        cartService.addItem(memberId, 12, 2);
                        return true;
                    } catch (DuplicateCartItemException expected) {
                        return false;
                    }
                };
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Boolean> first = pool.submit(add);
            Future<Boolean> second = pool.submit(add);
            assertThat(first.get(10, TimeUnit.SECONDS))
                    .isNotEqualTo(second.get(10, TimeUnit.SECONDS));
        }
        assertThat(cartService.listItems(memberId))
                .singleElement()
                .satisfies(item -> assertThat(item.quantity()).isEqualTo(2));
    }

    @Test
    @DisplayName("본인만 희망 수량을 교체하거나 항목을 삭제할 수 있다")
    void editsOnlyOwnedItem() {
        register(13);
        long id = cartService.addItem(memberId, 13, 2).skuId();
        UUID other = UUID.randomUUID();
        assertThatThrownBy(() -> cartService.changeQuantity(other, id, 4))
                .isInstanceOf(CartItemNotFoundException.class);
        assertThat(cartService.removeItems(other, List.of(id))).isZero();
        transactions.executeWithoutResult(
                status -> {
                    assertThat(cartService.listItems(memberId).getFirst().quantity()).isEqualTo(2);
                    cartService.changeQuantity(memberId, id, 3);
                    assertThat(cartService.listItems(memberId).getFirst().quantity()).isEqualTo(3);
                });
        assertThatThrownBy(() -> cartService.changeQuantity(memberId, id, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(cartService.listItems(memberId).getFirst().quantity()).isEqualTo(3);
        assertThat(cartService.removeItems(memberId, List.of(id))).isOne();
        assertThat(cartService.listItems(memberId)).isEmpty();
    }

    @Test
    @DisplayName("주문이 장바구니를 읽은 뒤 트랜잭션을 유지해도 다른 기기는 해당 행을 삭제할 수 있다")
    void deletionCommitsWhileSelectionTransactionIsStillOpen() {
        register(19);
        cartService.addItem(memberId, 19, 2);
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            transactions.executeWithoutResult(
                    status -> {
                        List<CartItemView> selected = cartService.listItems(memberId);
                        Future<Integer> deletion =
                                pool.submit(() -> cartService.removeItems(memberId, List.of(19L)));
                        assertThat(deletion).succeedsWithin(Duration.ofSeconds(5));
                        assertThat(selected.getFirst().quantity()).isEqualTo(2);
                    });
        }
        assertThat(cartService.listItems(memberId)).isEmpty();
    }

    @Test
    @DisplayName("구매 SKU를 다시 담아도 해당 회원의 현재 행만 삭제하고 정리 롤백 시 복구한다")
    void removesOnlyPurchasedRowsInCallerTransaction() {
        register(16);
        register(17);
        CartItemView original = cartService.addItem(memberId, 16, 2);
        CartItemView kept = cartService.addItem(memberId, 17, 1);
        UUID other = UUID.randomUUID();
        CartItemView otherItem = cartService.addItem(other, 16, 2);
        assertThat(cartService.removeItems(memberId, List.of(original.skuId()))).isOne();
        CartItemView readded = cartService.addItem(memberId, 16, 3);
        List<Long> purchased = List.of(16L);
        transactions.executeWithoutResult(
                status -> {
                    assertThat(cartService.removeItems(memberId, purchased)).isOne();
                    status.setRollbackOnly();
                });
        assertThat(cartService.listItems(memberId)).containsExactly(readded, kept);
        transactions.executeWithoutResult(
                status -> assertThat(cartService.removeItems(memberId, purchased)).isOne());
        transactions.executeWithoutResult(
                status -> assertThat(cartService.removeItems(memberId, purchased)).isZero());
        assertThat(cartService.listItems(memberId)).containsExactly(kept);
        assertThat(cartService.listItems(other)).containsExactly(otherItem);
    }

    @Test
    @DisplayName("다른 기기의 수량 변경이 먼저 잠그면 구매 SKU 정리는 커밋 후 변경된 행을 삭제한다")
    void cleanupWaitsForQuantityEdit() throws Exception {
        register(18);
        long id = cartService.addItem(memberId, 18, 2).skuId();
        CountDownLatch editing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch deleting = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> edit =
                    pool.submit(
                            () ->
                                    transactions.executeWithoutResult(
                                            status -> {
                                                cartService.changeQuantity(memberId, id, 3);
                                                editing.countDown();
                                                try {
                                                    if (!release.await(10, TimeUnit.SECONDS))
                                                        throw new AssertionError("수량 변경 대기 시간 초과");
                                                } catch (InterruptedException exception) {
                                                    Thread.currentThread().interrupt();
                                                    throw new AssertionError(exception);
                                                }
                                            }));
            try {
                assertThat(editing.await(5, TimeUnit.SECONDS)).isTrue();
                Future<Integer> cleanup =
                        pool.submit(
                                () ->
                                        transactions.execute(
                                                status -> {
                                                    deleting.countDown();
                                                    return cartService.removeItems(
                                                            memberId, List.of(18L));
                                                }));
                assertThat(deleting.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> cleanup.get(200, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);
                release.countDown();
                edit.get(5, TimeUnit.SECONDS);
                assertThat(cleanup.get(5, TimeUnit.SECONDS)).isOne();
            } finally {
                release.countDown();
            }
        }
        assertThat(cartService.listItems(memberId)).isEmpty();
    }

    @Test
    @Tag("migration")
    @DisplayName("운영 마이그레이션은 장바구니 다섯 열과 회원·SKU 복합 기본 키를 생성한다")
    void verifiesCartSchema() throws Exception {
        try (Connection connection = DriverManager.getConnection(url, user, password)) {
            DatabaseMetaData metadata = connection.getMetaData();
            try (ResultSet columns = metadata.getColumns(null, schema, "cart_item", null)) {
                List<String> names = new ArrayList<>();
                while (columns.next()) {
                    names.add(columns.getString("COLUMN_NAME"));
                    assertThat(columns.getString("IS_NULLABLE")).isEqualTo("NO");
                }
                assertThat(names)
                        .containsExactly(
                                "member_id", "sku_id", "quantity", "created_at", "updated_at");
            }
            try (ResultSet keys = metadata.getPrimaryKeys(null, schema, "cart_item")) {
                assertThat(keys.next()).isTrue();
                assertThat(keys.getString("COLUMN_NAME")).isEqualTo("member_id");
                assertThat(keys.next()).isTrue();
                assertThat(keys.getString("COLUMN_NAME")).isEqualTo("sku_id");
                assertThat(keys.next()).isFalse();
            }
            try (ResultSet references = metadata.getImportedKeys(null, schema, "cart_item")) {
                assertThat(references.next()).isFalse();
            }
        }
    }
}
