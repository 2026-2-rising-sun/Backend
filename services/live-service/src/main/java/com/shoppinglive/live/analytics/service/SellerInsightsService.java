package com.shoppinglive.live.analytics.service;

import static com.shoppinglive.live.analytics.service.EngagementRecorder.timestamp;
import static com.shoppinglive.live.analytics.service.SellerBroadcastStatsService.BROADCAST_PRODUCTS;
import static com.shoppinglive.live.analytics.service.SellerBroadcastStatsService.OWN_BROADCAST;
import static com.shoppinglive.live.analytics.service.SellerBroadcastStatsService.instant;
import static com.shoppinglive.live.analytics.service.SellerBroadcastStatsService.productParameter;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.live.analytics.dto.SellerInsights;
import com.shoppinglive.live.analytics.dto.SellerInsights.BroadcastOption;
import com.shoppinglive.live.analytics.dto.SellerInsights.Coupon;
import com.shoppinglive.live.analytics.dto.SellerInsights.Engagement;
import com.shoppinglive.live.analytics.dto.SellerInsights.EngagementSegment;
import com.shoppinglive.live.analytics.dto.SellerInsights.Filters;
import com.shoppinglive.live.analytics.dto.SellerInsights.FunnelStage;
import com.shoppinglive.live.analytics.dto.SellerInsights.Group;
import com.shoppinglive.live.analytics.dto.SellerInsights.GroupBy;
import com.shoppinglive.live.analytics.dto.SellerInsights.ProductOption;
import com.shoppinglive.live.analytics.dto.SellerInsights.Relations;
import com.shoppinglive.live.analytics.dto.SellerInsights.Stage;
import com.shoppinglive.live.analytics.dto.SellerInsights.ViewerFilter;
import com.shoppinglive.live.analytics.dto.SellerInsights.WatchTime;
import com.shoppinglive.live.client.commercecore.SellerProductClient;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 판매자 방송의 깔때기·묶음·관계 분석. 대상은 KST 방송 시작일이 기간에 드는 본인 방송이고 상품 상호작용·매출은 본인 상품만 센다. 깔때기와 묶음의 시청자는 회원
 * ID(없으면 브라우저 ID) 고유 수이고, 관계 표는 방송별 시청자 1명을 한 건으로 센다.
 */
@Service
public class SellerInsightsService {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final int DEFAULT_DAYS = 30;
    private static final int MIN_YEAR = 2000;
    private static final int MAX_YEAR = 2100;
    private static final int MAX_YEARS = 2;
    private static final List<String> WATCH_BUCKETS = List.of("1분 이하", "2~5분", "6~15분", "16분 이상");
    private static final List<String> WEEKDAYS = List.of("월", "화", "수", "목", "금", "토", "일");
    private static final String VIEWER_KEY = "COALESCE(member_id, CAST(viewer_id AS VARCHAR))";

    private final NamedParameterJdbcTemplate jdbc;
    private final SellerProductClient sellerProducts;

    public SellerInsightsService(
            NamedParameterJdbcTemplate jdbc, SellerProductClient sellerProducts) {
        this.jdbc = jdbc;
        this.sellerProducts = sellerProducts;
    }

    public record Query(
            LocalDate from,
            LocalDate to,
            Long broadcastId,
            Long productId,
            ViewerFilter viewer,
            GroupBy groupBy) {}

    private record Broadcast(long id, String title, Instant startedAt) {}

    public SellerInsights insights(String sellerId, String authorization, Query query) {
        requireSupportedDate(query.from());
        requireSupportedDate(query.to());
        if (query.from() != null && query.to() != null) {
            if (query.from().isAfter(query.to()))
                throw new BusinessException(ErrorCode.INVALID_REQUEST, "from 은 to 보다 늦을 수 없습니다.");
            requireSupportedSpan(query.from(), query.to());
        }
        Map<Long, String> products = sellerProducts.ownProducts(authorization);
        if (query.productId() != null && !products.containsKey(query.productId()))
            throw new BusinessException(ErrorCode.NOT_FOUND, "상품을 찾을 수 없습니다.");
        if (query.broadcastId() != null) requireOwnBroadcast(query.broadcastId(), sellerId);

        LocalDate to = query.to() != null ? query.to() : latestStartDate(sellerId, query.from());
        LocalDate from = query.from() != null ? query.from() : to.minusDays(DEFAULT_DAYS - 1);
        // from 만 준 경우에도 끝 날짜까지의 길이를 확인한다.
        requireSupportedSpan(from, to);
        List<Broadcast> period = broadcasts(sellerId, from, to);
        Set<Long> periodProducts = soldProducts(period, products.keySet());
        Filters filters =
                new Filters(
                        period.stream().map(b -> new BroadcastOption(b.id(), b.title())).toList(),
                        products.entrySet().stream()
                                .filter(e -> periodProducts.contains(e.getKey()))
                                .map(e -> new ProductOption(e.getKey(), e.getValue()))
                                .toList());

        // 상품 필터는 그 상품을 연결했거나 그 상품 주문이 남은 방송으로 대상을 좁힌 뒤 상품 상호작용·매출도 그 상품만 센다.
        Set<Long> carrying =
                query.productId() == null
                        ? null
                        : new HashSet<>(
                                jdbc.queryForList(
                                        "SELECT broadcast_id FROM "
                                                + BROADCAST_PRODUCTS
                                                + " sold WHERE product_id = :product",
                                        new MapSqlParameterSource("product", query.productId()),
                                        Long.class));
        List<Broadcast> scope =
                period.stream()
                        .filter(b -> query.broadcastId() == null || b.id() == query.broadcastId())
                        .filter(b -> carrying == null || carrying.contains(b.id()))
                        .toList();
        Collection<Long> targets =
                query.productId() == null
                        ? productParameter(products.keySet())
                        : List.of(query.productId());
        if (scope.isEmpty()) {
            return new SellerInsights(
                    from,
                    to,
                    filters,
                    Arrays.stream(FunnelStage.values()).map(s -> new Stage(s, 0)).toList(),
                    List.of(),
                    new Relations(
                            watchTime(new long[4][2]),
                            engagement(new long[3][2]),
                            List.of(new Coupon(true, 0, 0, 0), new Coupon(false, 0, 0, 0))));
        }
        var parameters =
                new MapSqlParameterSource("ids", scope.stream().map(Broadcast::id).toList())
                        .addValue("products", targets);
        return new SellerInsights(
                from,
                to,
                filters,
                funnel(parameters, query.viewer()),
                groups(parameters, query, scope, products),
                relations(parameters, query.viewer()));
    }

    private void requireOwnBroadcast(long broadcastId, String sellerId) {
        if (jdbc.queryForObject(
                        "SELECT COUNT(*) FROM broadcast b WHERE b.id = :id AND " + OWN_BROADCAST,
                        new MapSqlParameterSource("id", broadcastId).addValue("seller", sellerId),
                        Long.class)
                == 0) throw new BusinessException(ErrorCode.NOT_FOUND, "방송을 찾을 수 없습니다.");
    }

    // 터무니없는 날짜는 DB 시각 범위를 넘거나 날짜 계산이 넘치므로 입력 오류로 돌려준다.
    private static void requireSupportedDate(LocalDate date) {
        if (date != null && (date.getYear() < MIN_YEAR || date.getYear() > MAX_YEAR))
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST,
                    "from·to 는 " + MIN_YEAR + "~" + MAX_YEAR + "년이어야 합니다.");
    }

    private static void requireSupportedSpan(LocalDate from, LocalDate to) {
        if (from.plusYears(MAX_YEARS).isBefore(to))
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST, "조회 기간은 " + MAX_YEARS + "년을 넘을 수 없습니다.");
    }

    // 기본 기간의 끝은 오늘이 아니라 본인 방송의 최신 시작일이다. from 만 그보다 늦게 주면 from 하루를 본다.
    private LocalDate latestStartDate(String sellerId, LocalDate from) {
        OffsetDateTime latest =
                jdbc.queryForObject(
                        "SELECT MAX(b.started_at) FROM broadcast b WHERE " + OWN_BROADCAST,
                        new MapSqlParameterSource("seller", sellerId),
                        OffsetDateTime.class);
        LocalDate date =
                latest == null ? LocalDate.now(KST) : latest.atZoneSameInstant(KST).toLocalDate();
        return from != null && from.isAfter(date) ? from : date;
    }

    private List<Broadcast> broadcasts(String sellerId, LocalDate from, LocalDate to) {
        return jdbc.query(
                "SELECT b.id, b.title, b.started_at FROM broadcast b WHERE "
                        + OWN_BROADCAST
                        + " AND b.started_at >= :start AND b.started_at < :end"
                        + " ORDER BY b.started_at DESC, b.id DESC",
                new MapSqlParameterSource("seller", sellerId)
                        .addValue("start", timestamp(from.atStartOfDay(KST).toInstant()))
                        .addValue("end", timestamp(to.plusDays(1).atStartOfDay(KST).toInstant())),
                (rs, row) ->
                        new Broadcast(
                                rs.getLong("id"),
                                rs.getString("title"),
                                instant(rs, "started_at")));
    }

    private Set<Long> soldProducts(List<Broadcast> broadcasts, Collection<Long> products) {
        if (broadcasts.isEmpty()) return Set.of();
        return new HashSet<>(
                jdbc.queryForList(
                        "SELECT DISTINCT product_id FROM "
                                + BROADCAST_PRODUCTS
                                + " sold WHERE broadcast_id IN (:ids) AND product_id IN (:products)",
                        new MapSqlParameterSource(
                                        "ids", broadcasts.stream().map(Broadcast::id).toList())
                                .addValue("products", productParameter(products)),
                        Long.class));
    }

    // 로그인 여부로 시청 기록을 거른다. 귀속 주문은 회원 것뿐이라 GUEST 는 구매가 없다.
    private static String viewerCondition(ViewerFilter viewer) {
        return switch (viewer) {
            case ALL -> "";
            case MEMBER -> " AND member_id IS NOT NULL";
            case GUEST -> " AND member_id IS NULL";
        };
    }

    private static String buyerCondition(ViewerFilter viewer) {
        return viewer == ViewerFilter.GUEST ? " AND 1 = 0" : "";
    }

    private List<Stage> funnel(MapSqlParameterSource parameters, ViewerFilter viewer) {
        Map<String, Long> byType = new LinkedHashMap<>();
        jdbc.query(
                "SELECT type, COUNT(*) FROM (SELECT DISTINCT type, "
                        + VIEWER_KEY
                        + " AS viewer_key FROM broadcast_interaction"
                        + " WHERE broadcast_id IN (:ids) AND (type = 'BROADCAST_ENTER'"
                        + " OR (type IN ('PRODUCT_IMPRESSION', 'PRODUCT_DETAIL_CLICK', 'PRODUCT_BUY_CLICK')"
                        + " AND product_id IN (:products)))"
                        + viewerCondition(viewer)
                        + ") seen GROUP BY type",
                parameters,
                rs -> {
                    byType.put(rs.getString(1), rs.getLong(2));
                });
        long buyers =
                jdbc.queryForObject(
                        "SELECT COUNT(DISTINCT member_id) FROM broadcast_attributed_order"
                                + " WHERE broadcast_id IN (:ids) AND product_id IN (:products)"
                                + buyerCondition(viewer),
                        parameters,
                        Long.class);
        return List.of(
                new Stage(FunnelStage.ENTER, byType.getOrDefault("BROADCAST_ENTER", 0L)),
                new Stage(FunnelStage.IMPRESSION, byType.getOrDefault("PRODUCT_IMPRESSION", 0L)),
                new Stage(
                        FunnelStage.DETAIL_CLICK, byType.getOrDefault("PRODUCT_DETAIL_CLICK", 0L)),
                new Stage(FunnelStage.BUY_CLICK, byType.getOrDefault("PRODUCT_BUY_CLICK", 0L)),
                new Stage(FunnelStage.PURCHASE, buyers));
    }

    private static final class Totals {
        private long viewers;
        private long impressions;
        private long clicks;
        private long buyers;
        private long orders;
        private long amount;
    }

    private List<Group> groups(
            MapSqlParameterSource parameters,
            Query query,
            List<Broadcast> scope,
            Map<Long, String> products) {
        GroupBy groupBy = query.groupBy();
        // 실적이 없는 방송·요일·시간·상품도 0 으로 보이도록 키를 먼저 만든다. 맵 순서가 응답 순서다.
        Map<Long, String> labels = new LinkedHashMap<>();
        switch (groupBy) {
            case BROADCAST -> scope.forEach(b -> labels.put(b.id(), b.title()));
            case WEEKDAY ->
                    scope.stream()
                            .map(b -> b.startedAt().atZone(KST).getDayOfWeek().getValue())
                            .sorted()
                            .forEach(day -> labels.put((long) day, WEEKDAYS.get(day - 1)));
            case HOUR ->
                    scope.stream()
                            .map(b -> b.startedAt().atZone(KST).getHour())
                            .sorted()
                            .forEach(hour -> labels.put((long) hour, hour + "시"));
            case PRODUCT -> {
                Set<Long> sold = soldProducts(scope, products.keySet());
                products.forEach(
                        (id, name) -> {
                            if (sold.contains(id)
                                    && (query.productId() == null || query.productId().equals(id)))
                                labels.put(id, name);
                        });
            }
        }
        Map<Long, Totals> totals = new LinkedHashMap<>();
        labels.keySet().forEach(key -> totals.put(key, new Totals()));

        // 묶음 키 SQL 은 enum 에서 고른 고정 문자열이다.
        String key =
                switch (groupBy) {
                    case BROADCAST -> "b.id";
                    case PRODUCT -> "s.product_id";
                    case WEEKDAY ->
                            "CAST(EXTRACT(ISODOW FROM b.started_at AT TIME ZONE 'Asia/Seoul') AS BIGINT)";
                    case HOUR ->
                            "CAST(EXTRACT(HOUR FROM b.started_at AT TIME ZONE 'Asia/Seoul') AS BIGINT)";
                };
        String productActions =
                " AND s.type IN ('PRODUCT_IMPRESSION', 'PRODUCT_DETAIL_CLICK', 'PRODUCT_BUY_CLICK')"
                        + " AND s.product_id IN (:products)";
        // 상품 묶음의 시청자는 그 상품을 보거나 누른 사람이고, 나머지는 방송을 시청한 사람이다. 시청 분은 브라우저 단위로 먼저 접는다.
        String viewers =
                groupBy == GroupBy.PRODUCT
                        ? "broadcast_interaction s WHERE s.broadcast_id IN (:ids)"
                                + productActions
                                + viewerCondition(query.viewer())
                        : "(SELECT broadcast_id, viewer_id, member_id FROM viewer_watch_minute"
                                + " WHERE broadcast_id IN (:ids)"
                                + viewerCondition(query.viewer())
                                + " GROUP BY 1, 2, 3) s JOIN broadcast b ON b.id = s.broadcast_id";
        jdbc.query(
                "SELECT group_key, COUNT(*) FROM (SELECT DISTINCT "
                        + key
                        + " AS group_key, "
                        + VIEWER_KEY
                        + " AS viewer_key FROM "
                        + viewers
                        + ") seen GROUP BY group_key",
                parameters,
                rs -> {
                    Totals total = totals.get(rs.getLong(1));
                    if (total != null) total.viewers = rs.getLong(2);
                });
        jdbc.query(
                "SELECT "
                        + key
                        + ", COUNT(*) FILTER (WHERE s.type = 'PRODUCT_IMPRESSION'),"
                        + " COUNT(*) FILTER (WHERE s.type <> 'PRODUCT_IMPRESSION')"
                        + " FROM broadcast_interaction s JOIN broadcast b ON b.id = s.broadcast_id"
                        + " WHERE s.broadcast_id IN (:ids)"
                        + productActions
                        + viewerCondition(query.viewer())
                        + " GROUP BY 1",
                parameters,
                rs -> {
                    Totals total = totals.get(rs.getLong(1));
                    if (total == null) return;
                    total.impressions = rs.getLong(2);
                    total.clicks = rs.getLong(3);
                });
        jdbc.query(
                "SELECT "
                        + key
                        + ", COUNT(DISTINCT s.member_id), COUNT(*), SUM(s.amount)"
                        + " FROM broadcast_attributed_order s JOIN broadcast b ON b.id = s.broadcast_id"
                        + " WHERE s.broadcast_id IN (:ids) AND s.product_id IN (:products)"
                        + buyerCondition(query.viewer())
                        + " GROUP BY 1",
                parameters,
                rs -> {
                    Totals total = totals.get(rs.getLong(1));
                    if (total == null) return;
                    total.buyers = rs.getLong(2);
                    total.orders = rs.getLong(3);
                    total.amount = rs.getLong(4);
                });

        List<Group> groups = new ArrayList<>();
        totals.forEach(
                (id, total) ->
                        groups.add(
                                new Group(
                                        String.valueOf(id),
                                        labels.get(id),
                                        total.viewers,
                                        total.impressions,
                                        total.clicks,
                                        total.buyers,
                                        total.orders,
                                        total.amount)));
        if (groupBy == GroupBy.PRODUCT)
            groups.sort((left, right) -> Long.compare(right.amount(), left.amount()));
        return groups;
    }

    private Relations relations(MapSqlParameterSource parameters, ViewerFilter viewer) {
        long[][] byBucket = new long[4][2];
        long[][] bySegment = new long[3][2];
        // 시청 분을 (방송, 시청자) 한 건으로 접고 같은 방송의 구매·채팅·좋아요를 붙여 두 관계 표를 한 번에 센다.
        jdbc.query(
                """
                WITH browser AS (
                    SELECT broadcast_id, viewer_id, member_id, COUNT(*) AS minutes
                      FROM viewer_watch_minute
                     WHERE broadcast_id IN (:ids)%s
                     GROUP BY 1, 2, 3
                ), watch AS (
                    SELECT broadcast_id, %s AS viewer_key, member_id, SUM(minutes) AS minutes
                      FROM browser
                     GROUP BY 1, 2, 3
                ), buyer AS (
                    SELECT DISTINCT broadcast_id, member_id FROM broadcast_attributed_order
                     WHERE broadcast_id IN (:ids) AND product_id IN (:products)
                ), chatter AS (
                    SELECT DISTINCT broadcast_id, CAST(member_id AS VARCHAR) AS member_id
                      FROM broadcast_chat WHERE broadcast_id IN (:ids)
                ), liker AS (
                    SELECT broadcast_id, member_id FROM broadcast_member_like
                     WHERE broadcast_id IN (:ids) AND liked
                )
                SELECT CASE WHEN w.minutes <= 1 THEN 0 WHEN w.minutes <= 5 THEN 1
                            WHEN w.minutes <= 15 THEN 2 ELSE 3 END AS bucket,
                       CASE WHEN c.member_id IS NOT NULL THEN 0 WHEN l.member_id IS NOT NULL THEN 1
                            ELSE 2 END AS segment,
                       COUNT(*), COUNT(p.member_id)
                  FROM watch w
                  LEFT JOIN buyer p ON p.broadcast_id = w.broadcast_id AND p.member_id = w.member_id
                  LEFT JOIN chatter c ON c.broadcast_id = w.broadcast_id AND c.member_id = w.member_id
                  LEFT JOIN liker l ON l.broadcast_id = w.broadcast_id AND l.member_id = w.member_id
                 GROUP BY 1, 2
                """
                        .formatted(viewerCondition(viewer), VIEWER_KEY),
                parameters,
                rs -> {
                    int bucket = rs.getInt(1);
                    int segment = rs.getInt(2);
                    byBucket[bucket][0] += rs.getLong(3);
                    byBucket[bucket][1] += rs.getLong(4);
                    bySegment[segment][0] += rs.getLong(3);
                    bySegment[segment][1] += rs.getLong(4);
                });

        long[][] coupon = new long[2][2];
        jdbc.query(
                "SELECT EXISTS (SELECT 1 FROM broadcast_promotion_coupon_use u"
                        + " WHERE u.payment_group_number = o.payment_group_number) AS used,"
                        + " COUNT(*), SUM(o.amount) FROM broadcast_attributed_order o"
                        + " WHERE o.broadcast_id IN (:ids) AND o.product_id IN (:products)"
                        + buyerCondition(viewer)
                        + " GROUP BY 1",
                parameters,
                rs -> {
                    int index = rs.getBoolean(1) ? 0 : 1;
                    coupon[index][0] = rs.getLong(2);
                    coupon[index][1] = rs.getLong(3);
                });
        return new Relations(
                watchTime(byBucket),
                engagement(bySegment),
                List.of(coupon(true, coupon[0]), coupon(false, coupon[1])));
    }

    private static List<WatchTime> watchTime(long[][] counts) {
        List<WatchTime> rows = new ArrayList<>();
        for (int i = 0; i < WATCH_BUCKETS.size(); i++)
            rows.add(
                    new WatchTime(
                            WATCH_BUCKETS.get(i),
                            counts[i][0],
                            counts[i][1],
                            percent(counts[i][1], counts[i][0])));
        return rows;
    }

    private static List<EngagementSegment> engagement(long[][] counts) {
        return Arrays.stream(Engagement.values())
                .map(
                        segment -> {
                            long[] count = counts[segment.ordinal()];
                            return new EngagementSegment(
                                    segment, count[0], count[1], percent(count[1], count[0]));
                        })
                .toList();
    }

    private static Coupon coupon(boolean used, long[] totals) {
        long average = totals[0] == 0 ? 0 : Math.round((double) totals[1] / totals[0]);
        return new Coupon(used, totals[0], totals[1], average);
    }

    // 소수 둘째 자리에서 반올림한 백분율.
    private static double percent(long part, long whole) {
        return whole == 0 ? 0 : Math.round(part * 1000.0 / whole) / 10.0;
    }
}
