package com.shoppinglive.catalog.sales.repository;

import com.shoppinglive.catalog.client.commercecore.ProductIds;
import com.shoppinglive.catalog.client.commercecore.SalesInfo;
import com.shoppinglive.catalog.client.commercecore.SalesInfoUnavailableException;
import com.shoppinglive.catalog.client.commercecore.SalesStatus;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Commerce 판매정보의 조회용 사본({@code product_sales})을 읽고 쓴다. SKU(salesId) 하나에 행 하나다.
 *
 * <p>이전 Core 상품의 사본이다. 쓰는 경로는 초기 적재(backfill)의 {@link #insertIfAbsent} 하나다. 이 사본을 갱신하던 판매정보 이벤트는 새
 * Core가 보내지 않는다.
 */
@Repository
public class ProductSalesRepository {

    private static final String INSERT_IF_MISSING =
            """
        INSERT INTO product_sales (product_id, sales_id, price, status, available, version, updated_at)
        SELECT :productId, :salesId, :price, :status, :available, :version, :updatedAt
        WHERE NOT EXISTS (SELECT 1 FROM product_sales WHERE sales_id = :salesId)
        """;
    private static final long BACKFILL_VERSION = 0L;

    private final NamedParameterJdbcTemplate jdbc;

    public ProductSalesRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * backfill 경로. version 0 으로 없는 행만 INSERT 하고, 이미 있으면 건드리지 않는다.
     *
     * @return 새로 저장했으면 {@code true}
     */
    public boolean insertIfAbsent(SalesInfo info) {
        try {
            return insertIfMissing(info, BACKFILL_VERSION) == 1;
        } catch (DuplicateKeyException e) {
            // 다른 쓰기가 동시에 먼저 넣었다. 이미 있는 행과 같게 취급한다.
            return false;
        }
    }

    /** 기존 상품당 단일값 계약이다. 다중 SKU를 임의 대표값으로 축약하지 않는다. */
    public Map<Long, SalesInfo> findByProductIds(Collection<Long> productIds) {
        Map<Long, SalesInfo> result = new LinkedHashMap<>();
        for (SalesInfo info : findAllByProductIds(productIds)) {
            if (result.putIfAbsent(info.productId(), info) != null) {
                throw new SalesInfoUnavailableException("상품의 여러 SKU를 단일 판매정보로 조회할 수 없습니다.");
            }
        }
        return Map.copyOf(result);
    }

    /** SKU별 전체 사본 조회다. 상품별 대표 가격·합산 재고를 만들지 않는다. */
    public List<SalesInfo> findAllByProductIds(Collection<Long> productIds) {
        Set<Long> ids = ProductIds.distinct(productIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.query(
                "SELECT product_id, sales_id, price, status, available FROM product_sales "
                        + "WHERE product_id IN (:productIds) ORDER BY product_id,sales_id",
                Map.of("productIds", ids),
                (rs, rowNum) ->
                        new SalesInfo(
                                rs.getLong("product_id"),
                                rs.getLong("sales_id"),
                                rs.getLong("price"),
                                SalesStatus.valueOf(rs.getString("status")),
                                rs.getInt("available")));
    }

    private int insertIfMissing(SalesInfo info, long version) {
        return jdbc.update(INSERT_IF_MISSING, params(info, version));
    }

    private static Map<String, Object> params(SalesInfo info, long version) {
        return Map.of(
                "productId", info.productId(),
                "salesId", info.salesId(),
                "price", info.price(),
                "status", info.status().name(),
                "available", info.available(),
                "version", version,
                "updatedAt", OffsetDateTime.now(ZoneOffset.UTC));
    }
}
