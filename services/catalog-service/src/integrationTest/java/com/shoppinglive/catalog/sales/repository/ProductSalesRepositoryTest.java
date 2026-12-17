package com.shoppinglive.catalog.sales.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shoppinglive.catalog.client.commercecore.SalesInfo;
import com.shoppinglive.catalog.client.commercecore.SalesInfoUnavailableException;
import com.shoppinglive.catalog.client.commercecore.SalesStatus;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class ProductSalesRepositoryTest {

    private static final long PRODUCT = 1L;

    record Db(String label, String url, String user, String password) {
        @Override
        public String toString() {
            return label;
        }
    }

    record Fixture(ProductSalesRepository repository) {}

    static Stream<Db> databases() {
        Db h2 =
                new Db(
                        "h2",
                        "jdbc:h2:mem:product_sales_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
                        "sa",
                        "");
        String postgres = System.getenv("CATALOG_TEST_POSTGRES_URL");
        if (postgres == null || postgres.isBlank()) {
            return Stream.of(h2);
        }
        return Stream.of(
                h2,
                new Db(
                        "postgres",
                        postgres,
                        System.getenv().getOrDefault("CATALOG_TEST_POSTGRES_USER", "postgres"),
                        System.getenv()
                                .getOrDefault("CATALOG_TEST_POSTGRES_PASSWORD", "postgres")));
    }

    @ParameterizedTest
    @DisplayName("backfill 은 사본에 없는 판매정보를 저장해 그대로 조회된다")
    @MethodSource("databases")
    void newProductIsStored(Db db) {
        Fixture fixture = open(db);

        assertThat(fixture.repository().insertIfAbsent(sales(PRODUCT, 100))).isTrue();
        assertThat(stored(fixture)).containsEntry(PRODUCT, sales(PRODUCT, 100));
    }

    @ParameterizedTest
    @DisplayName("이미 저장된 행이 있으면 backfill 적재는 그 값을 덮어쓰지 않는다")
    @MethodSource("databases")
    void backfillDoesNotOverwriteExistingRow(Db db) {
        Fixture fixture = open(db);
        fixture.repository().insertIfAbsent(sales(PRODUCT, 100));

        assertThat(fixture.repository().insertIfAbsent(sales(PRODUCT, 50))).isFalse();
        assertThat(stored(fixture)).containsEntry(PRODUCT, sales(PRODUCT, 100));
    }

    @ParameterizedTest
    @DisplayName("조회 대상 중 사본에 행이 있는 상품만 반환하고, 빈 목록 조회는 빈 결과를 돌려준다")
    @MethodSource("databases")
    void findReturnsOnlyExistingRows(Db db) {
        Fixture fixture = open(db);
        fixture.repository().insertIfAbsent(sales(1L, 100));
        fixture.repository().insertIfAbsent(sales(2L, 200));

        assertThat(fixture.repository().findByProductIds(List.of(1L, 2L, 3L)))
                .isEqualTo(Map.of(1L, sales(1L, 100), 2L, sales(2L, 200)));
        assertThat(fixture.repository().findByProductIds(List.of())).isEmpty();
    }

    private static Fixture open(Db db) {
        DataSource dataSource = new DriverManagerDataSource(db.url(), db.user(), db.password());
        Flyway.configure().dataSource(dataSource).load().migrate();
        new NamedParameterJdbcTemplate(dataSource)
                .getJdbcOperations()
                .update("DELETE FROM product_sales");
        return new Fixture(new ProductSalesRepository(new NamedParameterJdbcTemplate(dataSource)));
    }

    private static Map<Long, SalesInfo> stored(Fixture fixture) {
        return fixture.repository().findByProductIds(List.of(PRODUCT));
    }

    private static SalesInfo sales(long productId, long price) {
        return new SalesInfo(productId, productId * 10L, price, SalesStatus.ON_SALE, 5);
    }

    @ParameterizedTest
    @DisplayName("한 상품의 여러 SKU를 별도 행으로 보존하고 단일값으로 축약하지 않는다")
    @MethodSource("databases")
    void storesMultipleSkusSeparately(Db db) {
        Fixture fixture = open(db);
        SalesInfo first = new SalesInfo(PRODUCT, 10L, 100, SalesStatus.ON_SALE, 5);
        SalesInfo second = new SalesInfo(PRODUCT, 11L, 200, SalesStatus.PRIVATE, 3);
        fixture.repository().insertIfAbsent(first);
        assertThat(fixture.repository().insertIfAbsent(second)).isTrue();
        assertThat(fixture.repository().findAllByProductIds(List.of(PRODUCT)))
                .containsExactly(first, second);
        assertThatThrownBy(() -> fixture.repository().findByProductIds(List.of(PRODUCT)))
                .isInstanceOf(SalesInfoUnavailableException.class);
    }
}
