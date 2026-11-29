package com.shoppinglive.live.analytics.service;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.live.analytics.dto.Metrics;
import com.shoppinglive.live.analytics.dto.SellerBroadcastStats.Detail;
import com.shoppinglive.live.analytics.dto.SellerBroadcastStats.Header;
import com.shoppinglive.live.analytics.dto.SellerBroadcastStats.Highlight;
import com.shoppinglive.live.analytics.dto.SellerBroadcastStats.Item;
import com.shoppinglive.live.analytics.dto.SellerBroadcastStats.Page;
import com.shoppinglive.live.analytics.dto.SellerBroadcastStats.Product;
import com.shoppinglive.live.analytics.dto.SellerBroadcastStats.Retention;
import com.shoppinglive.live.broadcast.entity.BroadcastStatus;
import com.shoppinglive.live.client.commercecore.SellerProductClient;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 판매자 본인 방송의 목록·상세 지표. 본인 방송은 시작한 적 있고 소유자가 요청 판매자인 방송이며 상품 연결과 무관하다. 매출과 상품 표는 본인 상품만 센다.
 * CommerceCore 호출 중 DB 연결을 쥐지 않도록 트랜잭션을 열지 않는다.
 */
@Service
public class SellerBroadcastStatsService {
    private static final int RETENTION_MINUTES = 60;

    // 방송의 상품은 현재 연결과 주문이 남은 상품이다. 연결을 해제해도 기록된 매출이 숨지 않는다. 같은 쌍이 여러 번 나올 수 있다.
    static final String BROADCAST_PRODUCTS =
            "(SELECT broadcast_id, product_id FROM broadcast_product"
                    + " UNION ALL SELECT broadcast_id, product_id FROM broadcast_attributed_order"
                    + " UNION ALL SELECT broadcast_id, product_id FROM broadcast_window_order)";

    // b 가 본인 방송인지 판정한다. 시작 시각이 있으면 LIVE 또는 ENDED 다. 소유자 없는 기존 방송은 통계에 나오지 않는다.
    static final String OWN_BROADCAST = "b.started_at IS NOT NULL AND b.seller_id = :seller";

    private static final String SUMMARY_COLUMNS =
            "b.id, b.title, b.status, b.started_at, b.ended_at, b.thumbnail_id";

    private final NamedParameterJdbcTemplate jdbc;
    private final SellerProductClient sellerProducts;

    public SellerBroadcastStatsService(
            NamedParameterJdbcTemplate jdbc, SellerProductClient sellerProducts) {
        this.jdbc = jdbc;
        this.sellerProducts = sellerProducts;
    }

    /** 본인 상품이 없을 때 {@code IN ()} 이 되지 않게 한다. 상품 ID 는 양수라 -1 은 아무 행과도 맞지 않는다. */
    static Collection<Long> productParameter(Collection<Long> productIds) {
        return productIds.isEmpty() ? List.of(-1L) : productIds;
    }

    public Page list(String sellerId, String authorization, String query, int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE)
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST, "page 는 0 이상, size 는 1~100 이어야 합니다.");
        Map<Long, String> products = sellerProducts.ownProducts(authorization);

        var parameters =
                new MapSqlParameterSource("seller", sellerId)
                        .addValue("title", titlePattern(query))
                        .addValue("size", size)
                        .addValue("offset", page * size);
        String filtered =
                " FROM broadcast b WHERE "
                        + OWN_BROADCAST
                        + " AND LOWER(b.title) LIKE :title ESCAPE '!'";
        long total = jdbc.queryForObject("SELECT COUNT(*)" + filtered, parameters, Long.class);
        List<Item> items =
                jdbc.query(
                        "SELECT "
                                + SUMMARY_COLUMNS
                                + ", (SELECT COUNT(*) FROM broadcast_interaction i"
                                + " WHERE i.broadcast_id = b.id AND i.type = 'BROADCAST_ENTER') AS enter_count"
                                + filtered
                                + " ORDER BY b.started_at DESC, b.id DESC LIMIT :size OFFSET :offset",
                        parameters,
                        (rs, row) -> {
                            Header header = header(rs);
                            return new Item(
                                    header.broadcastId(),
                                    header.title(),
                                    header.status(),
                                    header.startedAt(),
                                    header.endedAt(),
                                    rs.getLong("enter_count"),
                                    rs.getString("thumbnail_id"));
                        });

        List<Header> ended =
                jdbc.query(
                        "SELECT "
                                + SUMMARY_COLUMNS
                                + " FROM broadcast b WHERE b.status = 'ENDED' AND "
                                + OWN_BROADCAST
                                + " ORDER BY b.ended_at DESC, b.id DESC LIMIT 2",
                        parameters,
                        (rs, row) -> header(rs));
        return new Page(
                ended.isEmpty() ? null : highlight(ended.get(0), products),
                ended.size() < 2 ? null : highlight(ended.get(1), products),
                items,
                page,
                size,
                total,
                (int) ((total + size - 1) / size));
    }

    public Detail detail(String sellerId, String authorization, long broadcastId) {
        Map<Long, String> products = sellerProducts.ownProducts(authorization);
        Header header = own(broadcastId, sellerId);
        var parameters =
                new MapSqlParameterSource("id", broadcastId)
                        .addValue("products", productParameter(products.keySet()));
        return new Detail(
                header,
                metrics(broadcastId, products),
                productRows(parameters, products),
                retention(parameters));
    }

    private Header own(long broadcastId, String sellerId) {
        List<Header> found =
                jdbc.query(
                        "SELECT "
                                + SUMMARY_COLUMNS
                                + " FROM broadcast b WHERE b.id = :id AND "
                                + OWN_BROADCAST,
                        new MapSqlParameterSource("id", broadcastId).addValue("seller", sellerId),
                        (rs, row) -> header(rs));
        // 다른 판매자 방송의 존재를 드러내지 않도록 없는 방송과 구분하지 않는다.
        if (found.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND, "방송을 찾을 수 없습니다.");
        return found.get(0);
    }

    private Highlight highlight(Header header, Map<Long, String> products) {
        return new Highlight(
                header.broadcastId(),
                header.title(),
                header.startedAt(),
                header.endedAt(),
                metrics(header.broadcastId(), products));
    }

    private Metrics metrics(long broadcastId, Map<Long, String> products) {
        var parameters =
                new MapSqlParameterSource("id", broadcastId)
                        .addValue("products", productParameter(products.keySet()));
        // 평균 지속 시청 시간 = 시청 분 합계 / max(입장 수, 고유 브라우저 수).
        return jdbc.queryForObject(
                """
                WITH watch AS (
                    SELECT viewer_id, member_id, COUNT(*) AS minutes FROM viewer_watch_minute
                     WHERE broadcast_id = :id GROUP BY viewer_id, member_id
                ), watch_total AS (
                    SELECT COUNT(DISTINCT COALESCE(member_id, CAST(viewer_id AS VARCHAR))) AS viewers,
                           COUNT(DISTINCT viewer_id) AS browsers,
                           COALESCE(SUM(minutes), 0) AS minutes
                      FROM watch
                ), action AS (
                    SELECT COUNT(*) FILTER (WHERE type = 'BROADCAST_ENTER') AS enters,
                           COUNT(*) FILTER (WHERE type = 'SHARE') AS shares
                      FROM broadcast_interaction
                     WHERE broadcast_id = :id AND type IN ('BROADCAST_ENTER', 'SHARE')
                ), alert AS (
                    SELECT DISTINCT ON (member_id) member_id, type FROM broadcast_interaction
                     WHERE broadcast_id = :id AND type IN ('ALERT_SUBSCRIBE', 'ALERT_UNSUBSCRIBE')
                     ORDER BY member_id, occurred_at DESC, id DESC
                ), attributed AS (
                    SELECT COALESCE(SUM(amount), 0) AS amount, COUNT(*) AS orders,
                           COALESCE(SUM(quantity), 0) AS quantity
                      FROM broadcast_attributed_order
                     WHERE broadcast_id = :id AND product_id IN (:products)
                ), on_air AS (
                    SELECT COALESCE(SUM(amount), 0) AS amount, COUNT(*) AS orders,
                           COALESCE(SUM(quantity), 0) AS quantity
                      FROM broadcast_window_order
                     WHERE broadcast_id = :id AND product_id IN (:products)
                )
                SELECT action.enters, watch_total.viewers,
                       (SELECT COUNT(*) FROM broadcast_member_like
                         WHERE broadcast_id = :id AND liked) AS likes,
                       (SELECT COUNT(*) FROM broadcast_chat WHERE broadcast_id = :id) AS chats,
                       COALESCE(ROUND(watch_total.minutes * 60.0
                           / NULLIF(GREATEST(action.enters, watch_total.browsers), 0)), 0) AS avg_seconds,
                       (SELECT COUNT(*) FROM alert WHERE type = 'ALERT_SUBSCRIBE') AS alerts,
                       action.shares,
                       attributed.amount, attributed.orders, attributed.quantity,
                       on_air.amount, on_air.orders, on_air.quantity
                  FROM watch_total, action, attributed, on_air
                """,
                parameters,
                (rs, row) ->
                        new Metrics(
                                rs.getLong(1),
                                rs.getLong(2),
                                rs.getLong(3),
                                rs.getLong(4),
                                rs.getLong(5),
                                rs.getLong(6),
                                rs.getLong(7),
                                rs.getLong(8),
                                rs.getLong(9),
                                rs.getLong(10),
                                rs.getLong(11),
                                rs.getLong(12),
                                rs.getLong(13)));
    }

    // 연결된 본인 상품은 실적이 없어도 0 으로 보이고, 연결을 해제했어도 주문이 남은 본인 상품은 뒤에 붙인다.
    private List<Product> productRows(MapSqlParameterSource parameters, Map<Long, String> names) {
        List<Long> sold =
                jdbc.queryForList(
                        "SELECT s.product_id FROM (SELECT DISTINCT broadcast_id, product_id FROM "
                                + BROADCAST_PRODUCTS
                                + " pairs WHERE broadcast_id = :id AND product_id IN (:products)) s"
                                + " LEFT JOIN broadcast_product p"
                                + " ON p.broadcast_id = s.broadcast_id AND p.product_id = s.product_id"
                                + " ORDER BY p.position NULLS LAST, p.id, s.product_id",
                        parameters,
                        Long.class);
        Map<Long, long[]> attributed = sales(parameters, "broadcast_attributed_order");
        Map<Long, long[]> onAir = sales(parameters, "broadcast_window_order");
        Map<Long, Map<String, Long>> actions = new HashMap<>();
        jdbc.query(
                """
                SELECT product_id, type, COUNT(*) FROM broadcast_interaction
                 WHERE broadcast_id = :id AND product_id IN (:products)
                   AND type IN ('PRODUCT_IMPRESSION', 'PRODUCT_DETAIL_CLICK', 'PRODUCT_BUY_CLICK')
                 GROUP BY product_id, type
                """,
                parameters,
                rs -> {
                    actions.computeIfAbsent(rs.getLong(1), id -> new HashMap<>())
                            .put(rs.getString(2), rs.getLong(3));
                });

        List<Product> rows = new ArrayList<>();
        for (Long productId : sold) {
            long[] click = attributed.getOrDefault(productId, new long[3]);
            long[] window = onAir.getOrDefault(productId, new long[3]);
            Map<String, Long> action = actions.getOrDefault(productId, Map.of());
            rows.add(
                    new Product(
                            productId,
                            names.get(productId),
                            click[0],
                            click[1],
                            click[2],
                            window[0],
                            window[1],
                            window[2],
                            action.getOrDefault("PRODUCT_IMPRESSION", 0L),
                            action.getOrDefault("PRODUCT_DETAIL_CLICK", 0L),
                            action.getOrDefault("PRODUCT_BUY_CLICK", 0L)));
        }
        return rows;
    }

    /** 상품 ID → {금액, 주문 항목 수, 수량}. {@code table} 은 코드의 고정 값만 받는다. */
    private Map<Long, long[]> sales(MapSqlParameterSource parameters, String table) {
        Map<Long, long[]> sales = new LinkedHashMap<>();
        jdbc.query(
                "SELECT product_id, SUM(amount), COUNT(*), SUM(quantity) FROM "
                        + table
                        + " WHERE broadcast_id = :id AND product_id IN (:products) GROUP BY product_id",
                parameters,
                rs -> {
                    sales.put(
                            rs.getLong(1),
                            new long[] {rs.getLong(2), rs.getLong(3), rs.getLong(4)});
                });
        return sales;
    }

    private List<Retention> retention(MapSqlParameterSource parameters) {
        // viewersByMinutes[n] = 시청 분 행이 n 개인 브라우저 수. 61분 이상은 한 칸에 모은다.
        long[] viewersByMinutes = new long[RETENTION_MINUTES + 2];
        jdbc.query(
                """
                SELECT LEAST(minutes, 61), COUNT(*)
                  FROM (SELECT COUNT(*) AS minutes FROM viewer_watch_minute
                         WHERE broadcast_id = :id GROUP BY viewer_id) watch
                 GROUP BY 1
                """,
                parameters,
                rs -> {
                    viewersByMinutes[rs.getInt(1)] = rs.getLong(2);
                });
        Retention[] curve = new Retention[RETENTION_MINUTES + 1];
        long longer = 0;
        for (int minute = RETENTION_MINUTES; minute >= 0; minute--) {
            longer += viewersByMinutes[minute + 1];
            curve[minute] = new Retention(minute, longer);
        }
        return List.of(curve);
    }

    private static String titlePattern(String query) {
        String term = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        return "%" + term.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    private static Header header(ResultSet rs) throws SQLException {
        return new Header(
                rs.getLong("id"),
                rs.getString("title"),
                BroadcastStatus.valueOf(rs.getString("status")),
                instant(rs, "started_at"),
                instant(rs, "ended_at"));
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
