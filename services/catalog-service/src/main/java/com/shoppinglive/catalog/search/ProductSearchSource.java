package com.shoppinglive.catalog.search;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** Catalog 에 등록한 상품으로 검색 문서를 만든다. 공개 목록과 같은 기준으로, 판매 중이거나 품절인 상품만 문서가 된다. */
public class ProductSearchSource {
    private final NamedParameterJdbcTemplate jdbc;

    public ProductSearchSource(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @return 문서가 되는 상품만 담는다. 없는 id 는 ES 에서 지워야 하는 상품이다.
     */
    public Map<Long, ProductSearchDocument> load(Collection<Long> productIds) {
        Map<Long, ProductSearchDocument> documents = new HashMap<>();
        if (productIds.isEmpty()) return documents;
        jdbc.query(
                """
                SELECT p.id, p.name, p.description, p.category, p.seller_id, p.created_at,
                       p.brand_name, p.original_price, p.delivery_type,
                       p.publication_status = 'SOLD_OUT' AS sold_out,
                       COALESCE(MAX(v.score), 0) AS view_score,
                       COALESCE(MIN(CASE WHEN s.available > 0 THEN s.unit_price END), MIN(s.unit_price)) AS price
                FROM product p JOIN display_sku s ON s.product_id = p.id
                LEFT JOIN product_view_score v ON v.product_id = p.id
                WHERE p.id IN (:ids) AND p.deleted_at IS NULL
                  AND p.publication_status IN ('PUBLIC', 'SOLD_OUT')
                GROUP BY p.id, p.name, p.description, p.category, p.seller_id, p.created_at,
                         p.brand_name, p.original_price, p.delivery_type, p.publication_status
                """,
                Map.of("ids", productIds),
                rs -> {
                    long id = rs.getLong("id");
                    long price = rs.getLong("price");
                    Long originalPrice = rs.getObject("original_price", Long.class);
                    documents.put(
                            id,
                            new ProductSearchDocument(
                                    id,
                                    rs.getString("name"),
                                    rs.getString("description"),
                                    rs.getString("category"),
                                    rs.getString("seller_id"),
                                    price,
                                    rs.getBoolean("sold_out"),
                                    rs.getTimestamp("created_at").toInstant(),
                                    rs.getLong("view_score"),
                                    rs.getString("brand_name"),
                                    originalPrice != null && originalPrice > price,
                                    rs.getString("delivery_type")));
                });
        return documents;
    }
}
