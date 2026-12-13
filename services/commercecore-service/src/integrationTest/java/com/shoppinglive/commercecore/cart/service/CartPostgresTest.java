package com.shoppinglive.commercecore.cart.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shoppinglive.commercecore.cart.entity.CartItem;
import com.shoppinglive.commercecore.cart.exception.CartItemNotFoundException;
import com.shoppinglive.commercecore.cart.exception.DuplicateCartItemException;
import com.shoppinglive.commercecore.cart.repository.CartItemRepository;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.sku.event.SkuSnapshotOutbox;
import com.shoppinglive.commercecore.sku.exception.SkuNotFoundException;
import com.shoppinglive.commercecore.sku.repository.SkuRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.stream.LongStream;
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
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("postgres")
@SpringBootTest(
        classes = CartPostgresTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.jpa.hibernate.ddl-auto=validate")
class CartPostgresTest {
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
        org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration.class,
        DataSourceAutoConfiguration.class,
        HibernateJpaAutoConfiguration.class,
        TransactionAutoConfiguration.class
    })
    @EntityScan(basePackageClasses = {CartItem.class, Sku.class})
    @EnableJpaRepositories(basePackageClasses = {CartItemRepository.class, SkuRepository.class})
    @Import({CartService.class, CartOrderService.class, SkuService.class})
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
        try (var connection = DriverManager.getConnection(url, user, password);
                var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @MockitoBean SkuSnapshotOutbox skuOutbox;
    @Autowired CartService cart;
    @Autowired SkuRepository skus;
    @Autowired TransactionTemplate transactions;

    final UUID memberId = UUID.randomUUID();
    final String member = memberId.toString();

    void register(long skuId) {
        skus.saveAndFlush(Sku.create(skuId, 100, "seller", 500, 10));
    }

    @Test
    @DisplayName("SKU를 담으면 본인 목록만 바뀌고 재고는 그대로다")
    void addsWithoutReservation() {
        register(11);
        var item = cart.addItem(memberId, 11, 2);
        assertThat(cart.listItems(memberId)).containsExactly(item);
        assertThat(cart.listItems(UUID.randomUUID())).isEmpty();
        var sku = skus.findById(11L).orElseThrow();
        assertThat(sku.getAvailable()).isEqualTo(10);
        assertThat(sku.getReserved()).isZero();
        assertThatThrownBy(() -> cart.addItem(memberId, 999, 1))
                .isInstanceOf(SkuNotFoundException.class);
        assertThatThrownBy(() -> cart.addItem(memberId, 11, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("동시에 동일 SKU를 담으면 한 요청만 성공하고 중복 오류를 반환한다")
    void rejectsConcurrentDuplicate() throws Exception {
        register(12);
        var start = new CyclicBarrier(2);
        Callable<Boolean> add =
                () -> {
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        cart.addItem(memberId, 12, 2);
                        return true;
                    } catch (DuplicateCartItemException expected) {
                        return false;
                    }
                };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(add);
            var second = pool.submit(add);
            assertThat(first.get(10, TimeUnit.SECONDS))
                    .isNotEqualTo(second.get(10, TimeUnit.SECONDS));
        }
        assertThat(cart.listItems(memberId))
                .singleElement()
                .satisfies(item -> assertThat(item.quantity()).isEqualTo(2));
    }

    @Test
    @DisplayName("본인만 희망 수량을 교체하거나 항목을 삭제할 수 있다")
    void editsOnlyOwnedItem() {
        register(13);
        long id = cart.addItem(memberId, 13, 2).itemId();
        UUID other = UUID.randomUUID();
        assertThatThrownBy(() -> cart.changeQuantity(other, id, 4))
                .isInstanceOf(CartItemNotFoundException.class);
        assertThatThrownBy(() -> cart.removeItem(other, id))
                .isInstanceOf(CartItemNotFoundException.class);
        cart.changeQuantity(memberId, id, 3);
        assertThatThrownBy(() -> cart.changeQuantity(memberId, id, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(cart.listItems(memberId).getFirst().quantity()).isEqualTo(3);
        cart.removeItem(memberId, id);
        assertThat(cart.listItems(memberId)).isEmpty();
    }

    @Autowired CartOrderService cartOrders;

    @Test
    @DisplayName("본인 행을 ID순으로 선택하고 주문에 넘긴 수량은 장바구니 변경에 영향받지 않는다")
    void selectsOwnedSnapshot() {
        register(14);
        register(15);
        var first = cart.addItem(memberId, 14, 2);
        var second = cart.addItem(memberId, 15, 1);
        var ids = List.of(second.itemId(), first.itemId());
        var selected = transactions.execute(status -> cartOrders.selectItems(member, ids));
        cart.changeQuantity(memberId, first.itemId(), 3);
        assertThat(selected)
                .extracting(item -> item.itemId())
                .containsExactly(first.itemId(), second.itemId());
        assertThat(selected.getFirst().quantity()).isEqualTo(2);
        UUID other = UUID.randomUUID();
        assertThatThrownBy(
                        () ->
                                transactions.execute(
                                        status -> cartOrders.selectItems(other.toString(), ids)))
                .isInstanceOf(CartItemNotFoundException.class);
        assertThatThrownBy(() -> cartOrders.selectItems(member, ids))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    @DisplayName("선택 목록의 중복과 0건·101건을 거절하고 100건은 소유권을 확인한다")
    void validatesSelectionSize() {
        for (var ids :
                List.of(
                        List.<Long>of(),
                        List.of(1L, 1L),
                        LongStream.rangeClosed(1, 101).boxed().toList())) {
            assertThatThrownBy(
                            () ->
                                    transactions.execute(
                                            status -> cartOrders.selectItems(member, ids)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        var hundred = LongStream.rangeClosed(1, 100).boxed().toList();
        assertThatThrownBy(
                        () ->
                                transactions.execute(
                                        status -> cartOrders.selectItems(member, hundred)))
                .isInstanceOf(CartItemNotFoundException.class);
    }

    @Test
    @DisplayName("구매 SKU를 다시 담아도 해당 회원의 현재 행만 삭제하고 정리 롤백 시 복구한다")
    void removesOnlyPurchasedRowsInCallerTransaction() {
        register(16);
        register(17);
        var original = cart.addItem(memberId, 16, 2);
        var kept = cart.addItem(memberId, 17, 1);
        UUID other = UUID.randomUUID();
        var otherItem = cart.addItem(other, 16, 2);
        cart.removeItem(memberId, original.itemId());
        var readded = cart.addItem(memberId, 16, 3);
        var purchased = List.of(16L);
        assertThatThrownBy(() -> cartOrders.removePurchasedSkus(member, purchased))
                .isInstanceOf(IllegalTransactionStateException.class);
        transactions.executeWithoutResult(
                status -> {
                    assertThat(cartOrders.removePurchasedSkus(member, purchased)).isOne();
                    status.setRollbackOnly();
                });
        assertThat(cart.listItems(memberId)).containsExactly(readded, kept);
        transactions.executeWithoutResult(
                status -> assertThat(cartOrders.removePurchasedSkus(member, purchased)).isOne());
        transactions.executeWithoutResult(
                status -> assertThat(cartOrders.removePurchasedSkus(member, purchased)).isZero());
        assertThat(cart.listItems(memberId)).containsExactly(kept);
        assertThat(cart.listItems(other)).containsExactly(otherItem);
    }

    @Test
    @DisplayName("다른 기기의 수량 변경이 먼저 잠그면 구매 SKU 정리는 커밋 후 변경된 행을 삭제한다")
    void cleanupWaitsForQuantityEdit() throws Exception {
        register(18);
        long id = cart.addItem(memberId, 18, 2).itemId();
        var editing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var deleting = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var edit =
                    pool.submit(
                            () ->
                                    transactions.executeWithoutResult(
                                            status -> {
                                                cart.changeQuantity(memberId, id, 3);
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
                var cleanup =
                        pool.submit(
                                () ->
                                        transactions.execute(
                                                status -> {
                                                    deleting.countDown();
                                                    return cartOrders.removePurchasedSkus(
                                                            member, List.of(18L));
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
        assertThat(cart.listItems(memberId)).isEmpty();
    }

    @Test
    @DisplayName("본인 항목 100개를 한 번에 선택할 수 있다")
    void selectsOneHundredOwnedItems() {
        var ids = new ArrayList<Long>();
        transactions.executeWithoutResult(
                status -> {
                    for (long skuId = 1000; skuId < 1100; skuId++) {
                        register(skuId);
                        ids.add(cart.addItem(memberId, skuId, 1).itemId());
                    }
                });
        transactions.executeWithoutResult(
                status ->
                        assertThat(cartOrders.selectItems(member, ids.reversed()))
                                .extracting(item -> item.itemId())
                                .containsExactlyElementsOf(ids));
    }

    @Test
    @Tag("migration")
    @DisplayName("운영 마이그레이션은 장바구니 여섯 열과 기본 키·회원별 SKU 유일 제약을 생성한다")
    void verifiesCartSchema() throws Exception {
        try (var connection = DriverManager.getConnection(url, user, password)) {
            var metadata = connection.getMetaData();
            try (var columns = metadata.getColumns(null, schema, "cart_item", null)) {
                var names = new ArrayList<String>();
                while (columns.next()) {
                    names.add(columns.getString("COLUMN_NAME"));
                    assertThat(columns.getString("IS_NULLABLE")).isEqualTo("NO");
                }
                assertThat(names)
                        .containsExactly(
                                "id",
                                "member_id",
                                "sku_id",
                                "quantity",
                                "created_at",
                                "updated_at");
            }
            try (var keys = metadata.getPrimaryKeys(null, schema, "cart_item")) {
                assertThat(keys.next()).isTrue();
                assertThat(keys.getString("COLUMN_NAME")).isEqualTo("id");
                assertThat(keys.next()).isFalse();
            }
            try (var references = metadata.getImportedKeys(null, schema, "cart_item")) {
                assertThat(references.next()).isFalse();
            }
            try (var indexes = metadata.getIndexInfo(null, schema, "cart_item", true, false)) {
                var uniqueColumns = new ArrayList<String>();
                while (indexes.next()) {
                    if ("uk_cart_member_sku".equals(indexes.getString("INDEX_NAME"))) {
                        uniqueColumns.add(indexes.getString("COLUMN_NAME"));
                    }
                }
                assertThat(uniqueColumns).containsExactly("member_id", "sku_id");
            }
        }
    }
}
