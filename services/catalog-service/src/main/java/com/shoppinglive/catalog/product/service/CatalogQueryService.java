package com.shoppinglive.catalog.product.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.catalog.client.commercecore.SalesDisplayStatus;
import com.shoppinglive.catalog.image.ProductImageStorage;
import com.shoppinglive.catalog.product.dto.PublicProductItemResponse;
import com.shoppinglive.catalog.product.dto.PublicProductListResponse;
import com.shoppinglive.catalog.product.entity.DeliveryType;
import com.shoppinglive.catalog.product.entity.ProductCategory;
import com.shoppinglive.catalog.product.entity.PublicationStatus;
import com.shoppinglive.catalog.search.ProductSearch;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공개 목록. 판매자가 Catalog 에 등록한 상품만 보여 준다. ES 가 조건에 맞는 상품 id 를 정렬된 순서로 찾고, 이름, 사진, 가격, 재고, 판매 상태는
 * Catalog DB 에서 지금 값을 붙인다.
 *
 * <p>SKU 가 여러 개인 상품은 한 줄로 보여 준다. 가격은 재고가 있는 SKU 의 최저가이고 모두 품절이면 전체 SKU 의 최저가다. 재고는 모든 SKU 의 합이다. 가격
 * 범위는 ES 에 색인한 같은 대표 가격으로 거른다. ES 가 아직 반영하지 못해 지금은 공개 대상이 아닌 상품은 응답에서 뺀다.
 */
@Service
public class CatalogQueryService {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ProductSearch search;
    private final ProductImageStorage images;

    public CatalogQueryService(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            ProductSearch search,
            ProductImageStorage images) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.search = search;
        this.images = images;
    }

    @Transactional(readOnly = true)
    public PublicProductListResponse list(
            String query,
            SalesDisplayStatus status,
            ProductCategory category,
            String brand,
            Boolean onSale,
            DeliveryType deliveryType,
            Long minPrice,
            Long maxPrice,
            ProductSort sort,
            String cursor,
            int size) {
        String keyword = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        if ((query != null && query.length() > 100)
                || (status != null && !status.isPubliclyVisible())) {
            throw invalid("검색어는 100자 이하이며 공개 상태는 ON_SALE 또는 SOLD_OUT 이어야 합니다.");
        }
        if ((minPrice != null && minPrice < 0)
                || (maxPrice != null && maxPrice < 0)
                || (minPrice != null && maxPrice != null && minPrice > maxPrice)) {
            throw invalid("minPrice, maxPrice 는 0 이상이며 minPrice 는 maxPrice 보다 클 수 없습니다.");
        }
        String brandName = brand == null || brand.isBlank() ? null : brand.strip();
        boolean onSaleOnly = Boolean.TRUE.equals(onSale);
        ProductSort ordering = sort == null ? ProductSort.LATEST : sort;
        // 카테고리, 가격 범위가 없을 때는 그 조건 도입 전 커서와 같은 조건 문자열을 쓴다.
        String fingerprint =
                keyword
                        + "\n"
                        + status
                        + "\n"
                        + ordering
                        + (category == null ? "" : "\n" + category)
                        + (brandName == null ? "" : "\nbrand:" + brandName)
                        + (onSaleOnly ? "\nonSale" : "")
                        + (deliveryType == null ? "" : "\ndelivery:" + deliveryType)
                        + (minPrice == null && maxPrice == null
                                ? ""
                                : "\nprice:" + minPrice + "~" + maxPrice);
        List<Long> after = null;
        if (cursor != null && !cursor.isBlank()) {
            Position position = decode(cursor);
            if (!fingerprint.equals(position.fingerprint())) {
                throw invalid("cursor 는 같은 검색·상태·카테고리·브랜드·세일·배송 유형·가격 범위·정렬 조건에서만 사용할 수 있습니다.");
            }
            after = position.after();
        }
        ProductSearch.Page found =
                search.find(
                        keyword,
                        status,
                        category,
                        brandName,
                        onSaleOnly,
                        deliveryType,
                        minPrice,
                        maxPrice,
                        ordering,
                        after,
                        size);
        Map<Long, PublicProductItemResponse> rows = load(found.productIds());
        String next = found.hasNext() ? encode(new Position(fingerprint, found.lastSort())) : null;
        return new PublicProductListResponse(
                found.productIds().stream().map(rows::get).filter(Objects::nonNull).toList(),
                next,
                found.hasNext());
    }

    private Map<Long, PublicProductItemResponse> load(List<Long> ids) {
        Map<Long, PublicProductItemResponse> rows = new HashMap<>();
        if (ids.isEmpty()) return rows;
        jdbc.query(
                """
                SELECT p.id, p.name, p.image_key, p.publication_status, p.category, p.sale_enabled,
                       p.brand_name, p.original_price, p.free_shipping, p.delivery_type,
                       COALESCE(MIN(CASE WHEN s.available > 0 THEN s.unit_price END), MIN(s.unit_price)) AS price,
                       SUM(s.available) AS available
                FROM product p JOIN display_sku s ON s.product_id = p.id
                WHERE p.id IN (:ids) AND p.deleted_at IS NULL
                  AND p.publication_status IN ('PUBLIC', 'SOLD_OUT')
                GROUP BY p.id, p.name, p.image_key, p.publication_status, p.category, p.sale_enabled,
                         p.brand_name, p.original_price, p.free_shipping, p.delivery_type
                """,
                Map.of("ids", ids),
                rs -> {
                    String category = rs.getString("category");
                    String delivery = rs.getString("delivery_type");
                    long id = rs.getLong("id");
                    rows.put(
                            id,
                            new PublicProductItemResponse(
                                    id,
                                    rs.getString("name"),
                                    images.urlOf(rs.getString("image_key")),
                                    rs.getLong("price"),
                                    (int) Math.min(rs.getLong("available"), Integer.MAX_VALUE),
                                    PublicationStatus.valueOf(rs.getString("publication_status"))
                                            .displayStatus(),
                                    rs.getBoolean("sale_enabled"),
                                    category == null ? null : ProductCategory.valueOf(category),
                                    rs.getString("brand_name"),
                                    rs.getObject("original_price", Long.class),
                                    rs.getObject("free_shipping", Boolean.class),
                                    delivery == null ? null : DeliveryType.valueOf(delivery)));
                });
        return rows;
    }

    private Position decode(String cursor) {
        try {
            if (cursor.length() > 2048) throw new IllegalArgumentException();
            Position position =
                    Objects.requireNonNull(
                            mapper.readValue(
                                    Base64.getUrlDecoder().decode(cursor), Position.class));
            // 이전 형식 커서(createdAt, id, price)에는 after 가 없다.
            if (position.fingerprint() == null
                    || position.after() == null
                    || position.after().size() != 2
                    || position.after().contains(null)) {
                throw new IllegalArgumentException();
            }
            return position;
        } catch (Exception e) {
            throw invalid("cursor 값이 올바르지 않습니다.");
        }
    }

    private String encode(Position position) {
        try {
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(
                            mapper.writeValueAsString(position).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("목록 커서를 만들지 못했습니다.", e);
        }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.INVALID_REQUEST, message);
    }

    /**
     * @param after 페이지 마지막 상품의 ES 정렬 값. 최신순은 [생성 시각(밀리초), id], 가격순은 [대표 가격, id]
     */
    private record Position(String fingerprint, List<Long> after) {}
}
