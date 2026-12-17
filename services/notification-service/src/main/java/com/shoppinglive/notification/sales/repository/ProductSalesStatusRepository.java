package com.shoppinglive.notification.sales.repository;

import com.shoppinglive.notification.sales.entity.ProductSalesStatus;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 판매 상태 사본({@code product_sales_status})을 읽는다. 상품 하나에 행 하나다.
 *
 * <p>이 사본을 채우던 판매정보 이벤트는 새 Core가 보내지 않는다. SKU 재고 이벤트로 다시 채우는 일은 #518에서 한다.
 */
@Repository
public class ProductSalesStatusRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public ProductSalesStatusRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ProductSalesStatus> findByProductId(long productId) {
        return jdbc
                .query(
                        """
                        SELECT product_id, sales_id, snapshot_version, raw_status AS status
                        FROM product_sales_status WHERE product_id = :productId
                        """,
                        Map.of("productId", productId),
                        (rs, rowNum) ->
                                new ProductSalesStatus(
                                        rs.getLong("product_id"),
                                        rs.getLong("sales_id"),
                                        rs.getLong("snapshot_version"),
                                        rs.getString("status")))
                .stream()
                .findFirst();
    }
}
