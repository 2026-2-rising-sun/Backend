package com.shoppinglive.catalog.product.repository;

import com.shoppinglive.catalog.product.dto.ProductDisplays;
import com.shoppinglive.catalog.product.dto.RegisterProductRequest.InitialSku;
import com.shoppinglive.catalog.product.dto.SellerProductResponse;
import com.shoppinglive.catalog.product.dto.SkuOption;
import com.shoppinglive.catalog.product.entity.DeliveryType;
import com.shoppinglive.catalog.product.entity.ManagedProduct;
import com.shoppinglive.catalog.product.entity.OptionType;
import com.shoppinglive.catalog.product.entity.ProductCategory;
import com.shoppinglive.catalog.product.entity.PublicationStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/**
 * Catalog가 관리하는 상품과 옵션·SKU·표시 이력을 저장한다. 이전 Core의 사본(registration_key가 없는 행)은 다루지 않는다.
 *
 * <p>등록한 상품이나 SKU를 고칠 때는 먼저 {@link #lock}으로 상품 행을 잠근다. 버전과 상태는 여러 요청이 함께 바꾸기 때문이다.
 */
@Repository
public class ManagedProductRepository {
    private static final String SELECT_PRODUCT =
            """
            SELECT id, seller_id, name, description, image_key, category, brand_name, original_price, delivery_type,
                   publication_status, version, deleted_at IS NOT NULL AS deleted
            FROM product WHERE registration_key IS NOT NULL AND
            """;
    private static final RowMapper<ManagedProduct> PRODUCT =
            (rs, row) -> {
                String category = rs.getString("category");
                String delivery = rs.getString("delivery_type");
                return new ManagedProduct(
                        rs.getLong("id"),
                        rs.getString("seller_id"),
                        rs.getString("name"),
                        rs.getString("description"),
                        rs.getString("image_key"),
                        category == null ? null : ProductCategory.valueOf(category),
                        rs.getString("brand_name"),
                        rs.getObject("original_price", Long.class),
                        delivery == null ? null : DeliveryType.valueOf(delivery),
                        PublicationStatus.valueOf(rs.getString("publication_status")),
                        rs.getInt("version"),
                        rs.getBoolean("deleted"));
            };

    private final NamedParameterJdbcTemplate jdbc;

    public ManagedProductRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ManagedProduct> find(long productId) {
        return jdbc.query(SELECT_PRODUCT + " id = :id", Map.of("id", productId), PRODUCT).stream()
                .findFirst();
    }

    public Optional<ManagedProduct> findByRegistrationKey(String sellerId, String key) {
        return jdbc
                .query(
                        SELECT_PRODUCT + " seller_id = :seller AND registration_key = :key",
                        Map.of("seller", sellerId, "key", key),
                        PRODUCT)
                .stream()
                .findFirst();
    }

    /** 판매자의 상품을 최근 등록한 순서로 조회한다. 삭제한 상품은 뺀다. */
    public List<ManagedProduct> findBySeller(String sellerId, int limit, long offset) {
        return jdbc.query(
                SELECT_PRODUCT
                        + " seller_id = :seller AND deleted_at IS NULL ORDER BY id DESC LIMIT :limit OFFSET :offset",
                Map.of("seller", sellerId, "limit", limit, "offset", offset),
                PRODUCT);
    }

    public long countBySeller(String sellerId) {
        return jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM product
                WHERE registration_key IS NOT NULL AND seller_id = :seller AND deleted_at IS NULL
                """,
                Map.of("seller", sellerId),
                Long.class);
    }

    public Optional<ManagedProduct> lock(long productId) {
        return jdbc
                .query(SELECT_PRODUCT + " id = :id FOR UPDATE", Map.of("id", productId), PRODUCT)
                .stream()
                .findFirst();
    }

    /**
     * 상품과 버전 1의 표시 이력을 저장한다.
     *
     * @throws org.springframework.dao.DuplicateKeyException 같은 판매자가 같은 키로 이미 등록함
     */
    public long insertProduct(
            String sellerId,
            String registrationKey,
            String name,
            String description,
            String imageKey,
            ProductCategory category,
            String brandName,
            Long originalPrice,
            DeliveryType deliveryType) {
        Long productId =
                jdbc.queryForObject("SELECT nextval('product_id_seq')", Map.of(), Long.class);
        jdbc.update(
                """
                INSERT INTO product (id, seller_id, registration_key, name, description, image_key, category,
                                     brand_name, original_price, delivery_type, publication_status, version, created_at, updated_at)
                VALUES (:id, :seller, :key, :name, :description, :image, :category,
                        :brand, :originalPrice, :delivery, 'PREPARING', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """,
                new MapSqlParameterSource("id", productId)
                        .addValue("seller", sellerId)
                        .addValue("key", registrationKey)
                        .addValue("name", name)
                        .addValue("description", description)
                        .addValue("image", imageKey)
                        .addValue("category", category == null ? null : category.name())
                        .addValue("brand", brandName)
                        .addValue("originalPrice", originalPrice)
                        .addValue("delivery", deliveryType == null ? null : deliveryType.name()));
        saveHistory(productId);
        return productId;
    }

    /**
     * 이름·설명·사진·카테고리·브랜드명·정가·배송 유형과 버전을 바꾸고 검색에 반영하도록 한다. 버전이 올라간 수정은 {@link #saveHistory}도 함께 부른다.
     */
    public void updateProduct(ManagedProduct product) {
        jdbc.update(
                """
                UPDATE product SET name = :name, description = :description, image_key = :image,
                       category = :category, brand_name = :brand, original_price = :originalPrice,
                       delivery_type = :delivery, version = :version, updated_at = CURRENT_TIMESTAMP
                WHERE id = :id
                """,
                new MapSqlParameterSource("id", product.productId())
                        .addValue("name", product.name())
                        .addValue("description", product.description())
                        .addValue("image", product.imageKey())
                        .addValue(
                                "category",
                                product.category() == null ? null : product.category().name())
                        .addValue("brand", product.brandName())
                        .addValue("originalPrice", product.originalPrice())
                        .addValue(
                                "delivery",
                                product.deliveryType() == null
                                        ? null
                                        : product.deliveryType().name())
                        .addValue("version", product.version()));
        requestIndexing(product.productId());
    }

    /** 같은 트랜잭션에서 남겨야 저장과 색인 요청이 함께 확정된다. 부분 색인이 몇 초 안에 검색 문서를 다시 만들거나 지운다. */
    private void requestIndexing(long productId) {
        jdbc.update("INSERT INTO index_task (product_id) VALUES (:id)", Map.of("id", productId));
    }

    /** 현재 상품의 표시 정보를 현재 버전의 이력으로 남긴다. */
    public void saveHistory(long productId) {
        jdbc.update(
                """
                INSERT INTO product_display_history (product_id, product_version, name, description, image_key)
                SELECT id, version, name, description, image_key FROM product WHERE id = :id
                """,
                Map.of("id", productId));
    }

    /** 이력과 SKU는 남기고, Core에서 판매를 끝내도록 모든 SKU를 다시 처리 대상으로 만든다. */
    public void markDeleted(long productId) {
        jdbc.update(
                """
                UPDATE product SET deleted_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP,
                       sale_enabled = FALSE, publication_status = 'PRIVATE'
                WHERE id = :id
                """,
                Map.of("id", productId));
        jdbc.update(
                "UPDATE display_sku SET core_synced = FALSE WHERE product_id = :id",
                Map.of("id", productId));
        requestIndexing(productId);
    }

    public void insertSkus(long productId, List<InitialSku> skus) {
        List<Long> skuIds =
                insertAndReturnIds(
                        "INSERT INTO display_sku (product_id, unit_price, available) VALUES (:product, :price, :available)",
                        "sku_id",
                        skus.stream()
                                .map(
                                        sku ->
                                                new MapSqlParameterSource("product", productId)
                                                        .addValue("price", sku.price())
                                                        .addValue("available", sku.initialStock()))
                                .toList());
        Map<SkuOption, Long> valueIds = insertOptions(productId, skus);
        List<SqlParameterSource> links = new ArrayList<>();
        for (int i = 0; i < skus.size(); i++) {
            for (SkuOption option : skus.get(i).options()) {
                links.add(
                        new MapSqlParameterSource("sku", skuIds.get(i))
                                .addValue("value", valueIds.get(option)));
            }
        }
        jdbc.batchUpdate(
                "INSERT INTO sku_option_value (sku_id, option_value_id) VALUES (:sku, :value)",
                links.toArray(SqlParameterSource[]::new));
    }

    /** 옵션 값은 입력에 처음 나온 순서를 지킨다. 모든 SKU의 옵션 종류가 같다는 것은 호출 전에 확인한다. */
    private Map<SkuOption, Long> insertOptions(long productId, List<InitialSku> skus) {
        Map<SkuOption, Long> valueIds = new HashMap<>();
        List<OptionType> types = skus.getFirst().options().stream().map(SkuOption::type).toList();
        List<Long> optionIds =
                insertAndReturnIds(
                        "INSERT INTO product_option (product_id, option_type) VALUES (:product, :type)",
                        "product_option_id",
                        types.stream()
                                .map(
                                        type ->
                                                new MapSqlParameterSource("product", productId)
                                                        .addValue("type", type.name()))
                                .toList());
        for (int i = 0; i < types.size(); i++) {
            OptionType type = types.get(i);
            long optionId = optionIds.get(i);
            List<SkuOption> values =
                    skus.stream()
                            .flatMap(sku -> sku.options().stream())
                            .filter(option -> option.type() == type)
                            .distinct()
                            .toList();
            List<MapSqlParameterSource> rows = new ArrayList<>();
            for (int position = 0; position < values.size(); position++) {
                rows.add(
                        new MapSqlParameterSource("option", optionId)
                                .addValue("label", values.get(position).value())
                                .addValue("position", position));
            }
            List<Long> ids =
                    insertAndReturnIds(
                            "INSERT INTO product_option_value (product_option_id, display_label, position) VALUES (:option, :label, :position)",
                            "option_value_id",
                            rows);
            for (int j = 0; j < values.size(); j++) valueIds.put(values.get(j), ids.get(j));
        }
        return valueIds;
    }

    private List<Long> insertAndReturnIds(
            String sql, String idColumn, List<MapSqlParameterSource> rows) {
        if (rows.isEmpty()) return List.of();
        var keys = new GeneratedKeyHolder();
        jdbc.batchUpdate(
                sql, rows.toArray(SqlParameterSource[]::new), keys, new String[] {idColumn});
        return keys.getKeyList().stream()
                .map(key -> ((Number) key.values().iterator().next()).longValue())
                .toList();
    }

    public List<SellerProductResponse.Sku> findSkus(long productId) {
        return findSkus(List.of(productId)).getOrDefault(productId, List.of());
    }

    /** 여러 상품의 SKU와 옵션을 상품 수와 관계없이 쿼리 두 번으로 조회해 상품 ID별로 묶는다. */
    public Map<Long, List<SellerProductResponse.Sku>> findSkus(Collection<Long> productIds) {
        if (productIds.isEmpty()) return Map.of();
        record Row(long productId, long skuId, long price, int available) {}
        List<Row> rows =
                jdbc.query(
                        "SELECT product_id, sku_id, unit_price, available FROM display_sku WHERE product_id IN (:ids) ORDER BY sku_id",
                        Map.of("ids", productIds),
                        (rs, n) ->
                                new Row(
                                        rs.getLong("product_id"),
                                        rs.getLong("sku_id"),
                                        rs.getLong("unit_price"),
                                        rs.getInt("available")));
        Map<Long, List<SkuOption>> options = findOptions(rows.stream().map(Row::skuId).toList());
        Map<Long, List<SellerProductResponse.Sku>> skus = new HashMap<>();
        for (Row row : rows) {
            skus.computeIfAbsent(row.productId(), id -> new ArrayList<>())
                    .add(
                            new SellerProductResponse.Sku(
                                    row.skuId(),
                                    options.getOrDefault(row.skuId(), List.of()),
                                    row.price(),
                                    row.available()));
        }
        return skus;
    }

    /** 요청한 버전의 이름·사진과 상품의 현재 주문 가능 여부, SKU의 현재 옵션. 없는 버전과 상품에 속하지 않는 SKU는 결과에 없다. */
    public List<DisplayRow> findDisplays(Collection<ProductDisplays.Item> items) {
        if (items.isEmpty()) return List.of();
        return withOptions(
                jdbc.query(
                        """
                        SELECT s.sku_id, h.product_version, h.name, h.image_key, p.publication_status,
                               p.deleted_at IS NOT NULL AS deleted, p.brand_name, p.original_price
                        FROM display_sku s
                        JOIN product_display_history h ON h.product_id = s.product_id
                        JOIN product p ON p.id = s.product_id
                        WHERE (s.sku_id, h.product_id, h.product_version) IN (:items)
                        """,
                        Map.of(
                                "items",
                                items.stream()
                                        .map(
                                                item ->
                                                        new Object[] {
                                                            item.skuId(),
                                                            item.productId(),
                                                            item.version()
                                                        })
                                        .toList()),
                        ManagedProductRepository::displayRow));
    }

    /** SKU가 속한 상품의 현재 버전과 이름·사진. 상품 행에서 함께 읽어 서로 다른 버전이 섞이지 않는다. 없는 SKU는 결과에 없다. */
    public List<DisplayRow> findCurrentDisplays(Collection<Long> skuIds) {
        return withOptions(
                jdbc.query(
                        """
                        SELECT s.sku_id, p.version AS product_version, p.name, p.image_key, p.publication_status,
                               p.deleted_at IS NOT NULL AS deleted, p.brand_name, p.original_price
                        FROM display_sku s
                        JOIN product p ON p.id = s.product_id
                        WHERE s.sku_id IN (:ids)
                        """,
                        Map.of("ids", skuIds),
                        ManagedProductRepository::displayRow));
    }

    /** 분류가 있는 모든 상품을 찾는다. 지난 판매도 분류별로 집계하므로 숨기거나 삭제한 상품을 포함한다. */
    public List<CategoryRow> findCategories() {
        return jdbc.query(
                "SELECT id, category FROM product WHERE category IS NOT NULL ORDER BY id",
                (rs, row) -> new CategoryRow(rs.getLong("id"), rs.getString("category")));
    }

    private static DisplayRow displayRow(ResultSet rs, int row) throws SQLException {
        return new DisplayRow(
                rs.getLong("sku_id"),
                rs.getInt("product_version"),
                rs.getString("name"),
                rs.getString("image_key"),
                !rs.getBoolean("deleted")
                        && PublicationStatus.valueOf(rs.getString("publication_status"))
                                .orderable(),
                rs.getString("brand_name"),
                rs.getObject("original_price", Long.class),
                List.of());
    }

    private List<DisplayRow> withOptions(List<DisplayRow> rows) {
        Map<Long, List<SkuOption>> options =
                findOptions(rows.stream().map(DisplayRow::skuId).distinct().toList());
        return rows.stream()
                .map(
                        row ->
                                new DisplayRow(
                                        row.skuId(),
                                        row.version(),
                                        row.name(),
                                        row.imageKey(),
                                        row.orderable(),
                                        row.brandName(),
                                        row.originalPrice(),
                                        options.getOrDefault(row.skuId(), List.of())))
                .toList();
    }

    private Map<Long, List<SkuOption>> findOptions(Collection<Long> skuIds) {
        Map<Long, List<SkuOption>> options = new HashMap<>();
        if (skuIds.isEmpty()) return options;
        jdbc.query(
                """
                SELECT l.sku_id, o.option_type, v.display_label
                FROM sku_option_value l
                JOIN product_option_value v ON v.option_value_id = l.option_value_id
                JOIN product_option o ON o.product_option_id = v.product_option_id
                WHERE l.sku_id IN (:ids)
                ORDER BY l.sku_id, o.product_option_id
                """,
                Map.of("ids", skuIds),
                (ResultSet rs) -> {
                    options.computeIfAbsent(rs.getLong("sku_id"), id -> new ArrayList<>())
                            .add(
                                    new SkuOption(
                                            OptionType.valueOf(rs.getString("option_type")),
                                            rs.getString("display_label")));
                });
        return options;
    }

    /**
     * Core에 아직 반영하지 못한 SKU를 ID 순서로 조회한다.
     *
     * @param productId null이면 모든 상품
     */
    public List<PendingSku> findPendingSkus(Long productId, long afterSkuId, int limit) {
        return jdbc.query(
                """
                SELECT s.sku_id, s.product_id, p.seller_id, s.unit_price, s.available,
                       p.deleted_at IS NOT NULL AS deleted
                FROM display_sku s JOIN product p ON p.id = s.product_id
                WHERE NOT s.core_synced AND s.sku_id > :after
                """
                        + (productId == null ? "" : " AND s.product_id = :product ")
                        + " ORDER BY s.sku_id LIMIT :limit",
                new MapSqlParameterSource("after", afterSkuId)
                        .addValue("product", productId)
                        .addValue("limit", limit),
                ManagedProductRepository::pendingSku);
    }

    private static PendingSku pendingSku(ResultSet rs, int row) throws SQLException {
        return new PendingSku(
                rs.getLong("sku_id"),
                rs.getLong("product_id"),
                rs.getString("seller_id"),
                rs.getLong("unit_price"),
                rs.getInt("available"),
                rs.getBoolean("deleted"));
    }

    /** 상품에 속한 SKU가 Core 등록을 마쳤는지. 상품에 없는 SKU면 빈 값이다. */
    public Optional<Boolean> findCoreSynced(long productId, long skuId) {
        return jdbc
                .queryForList(
                        "SELECT core_synced FROM display_sku WHERE product_id = :product AND sku_id = :sku",
                        Map.of("product", productId, "sku", skuId),
                        Boolean.class)
                .stream()
                .findFirst();
    }

    public Optional<Long> findProductId(long skuId) {
        return jdbc
                .queryForList(
                        "SELECT product_id FROM display_sku WHERE sku_id = :id",
                        Map.of("id", skuId),
                        Long.class)
                .stream()
                .findFirst();
    }

    /** Core에서 이미 바뀐 가격을 화면과 검색에 보여줄 값으로 저장한다. 상품 행을 잠근 뒤 호출한다. */
    public void updatePrice(long productId, long skuId, long price) {
        int updated =
                jdbc.update(
                        "UPDATE display_sku SET unit_price = :price WHERE sku_id = :id AND unit_price <> :price",
                        Map.of("price", price, "id", skuId));
        if (updated > 0) requestIndexing(productId);
    }

    /** Core의 현재 재고를 저장한다. 품절 여부가 바뀔 때만 공개 상태와 대표 가격이 달라지므로 그때만 검색에 반영한다. 상품 행을 잠근 뒤 호출한다. */
    public void updateAvailable(ManagedProduct product, long skuId, int available) {
        int previous =
                jdbc.queryForObject(
                        "SELECT available FROM display_sku WHERE sku_id = :id",
                        Map.of("id", skuId),
                        Integer.class);
        if (previous == available) return;
        jdbc.update(
                "UPDATE display_sku SET available = :available WHERE sku_id = :id",
                Map.of("available", available, "id", skuId));
        if ((previous > 0) == (available > 0)) return;
        updateStatus(product);
        requestIndexing(product.productId());
    }

    /** SKU를 처리 완료로 표시하고 상품의 공개 상태를 다시 정한다. 상품 행을 잠근 뒤 호출한다. */
    public void markSynced(ManagedProduct product, long skuId) {
        jdbc.update(
                "UPDATE display_sku SET core_synced = TRUE WHERE sku_id = :id",
                Map.of("id", skuId));
        if (updateStatus(product)) requestIndexing(product.productId());
    }

    /**
     * SKU의 등록 여부와 재고로 공개 상태를 다시 정한다.
     *
     * @return 상태가 바뀌었으면 true
     */
    private boolean updateStatus(ManagedProduct product) {
        PublicationStatus status =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(CASE WHEN NOT core_synced THEN 1 END) AS unsynced, MAX(available) AS most_available
                        FROM display_sku WHERE product_id = :id
                        """,
                        Map.of("id", product.productId()),
                        (rs, row) ->
                                product.status()
                                        .recalculate(
                                                rs.getInt("unsynced") == 0,
                                                rs.getInt("most_available") > 0));
        if (status == product.status()) return false;
        jdbc.update(
                "UPDATE product SET publication_status = :status, updated_at = CURRENT_TIMESTAMP WHERE id = :id",
                Map.of("status", status.name(), "id", product.productId()));
        return true;
    }

    public record DisplayRow(
            long skuId,
            int version,
            String name,
            String imageKey,
            boolean orderable,
            String brandName,
            Long originalPrice,
            List<SkuOption> options) {}

    public record CategoryRow(long productId, String category) {}

    public record PendingSku(
            long skuId,
            long productId,
            String sellerId,
            long price,
            int available,
            boolean productDeleted) {}
}
