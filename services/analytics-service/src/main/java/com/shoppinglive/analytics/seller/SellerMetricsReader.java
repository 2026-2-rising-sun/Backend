package com.shoppinglive.analytics.seller;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** ClickHouse 의 판매자 지표 뷰를 읽는다. 뷰가 중복 제거와 한국 날짜 계산을 끝냈으므로 여기서는 기간 합계만 낸다. */
@Component
public class SellerMetricsReader {
    static final int RANKING_SIZE = 20;
    private static final Logger log = LoggerFactory.getLogger(SellerMetricsReader.class);

    private final JdbcClient clickHouse;

    public SellerMetricsReader(JdbcClient clickHouse) {
        this.clickHouse = clickHouse;
    }

    public record SalesSummary(
            long orderCount,
            long quantity,
            long salesAmount,
            long refundAmount,
            long netSalesAmount) {}

    public record SkuRanking(
            long skuId,
            long productId,
            String productName,
            String optionName,
            long quantity,
            long salesAmount,
            long refundAmount) {}

    public record CouponPerformance(
            String couponId,
            String name,
            long issuedCount,
            long usedCount,
            long orderCount,
            long discountAmount,
            long salesAmount) {}

    public SalesSummary salesSummary(String sellerId, LocalDate from, LocalDate to) {
        return read(
                () ->
                        clickHouse
                                .sql(
                                        """
                                        SELECT sum(orders), sum(quantity), sum(gmv), sum(refund), sum(net_sales)
                                        FROM analytics.v_seller_sales_daily
                                        WHERE seller_id = ? AND day BETWEEN ? AND ?
                                        """)
                                .params(sellerId, from, to)
                                .query(
                                        (row, index) ->
                                                new SalesSummary(
                                                        row.getLong(1),
                                                        row.getLong(2),
                                                        row.getLong(3),
                                                        row.getLong(4),
                                                        row.getLong(5)))
                                .single());
    }

    public List<SkuRanking> skuRankings(String sellerId, LocalDate from, LocalDate to) {
        return read(
                () ->
                        clickHouse
                                .sql(
                                        """
                                        SELECT sku_id, any(product_id), argMax(product_name, day), argMax(option_name, day),
                                               sum(quantity), sum(gmv) AS sales, sum(refund)
                                        FROM analytics.v_seller_sku_daily
                                        WHERE seller_id = ? AND day BETWEEN ? AND ?
                                        GROUP BY sku_id
                                        ORDER BY sales DESC, sku_id
                                        LIMIT ?
                                        """)
                                .params(sellerId, from, to, RANKING_SIZE)
                                .query(
                                        (row, index) ->
                                                new SkuRanking(
                                                        row.getLong(1),
                                                        row.getLong(2),
                                                        row.getString(3),
                                                        row.getString(4),
                                                        row.getLong(5),
                                                        row.getLong(6),
                                                        row.getLong(7)))
                                .list());
    }

    public List<CouponPerformance> couponPerformance(
            String sellerId, LocalDate from, LocalDate to) {
        return read(
                () ->
                        clickHouse
                                .sql(
                                        """
                                        SELECT coupon_id, any(name), sum(issued), sum(issued_used), sum(orders),
                                               sum(discount), sum(gmv) AS sales
                                        FROM analytics.v_seller_coupon_daily
                                        WHERE seller_id = ? AND day BETWEEN ? AND ?
                                        GROUP BY coupon_id
                                        ORDER BY sales DESC, coupon_id
                                        """)
                                .params(sellerId, from, to)
                                .query(
                                        (row, index) ->
                                                new CouponPerformance(
                                                        row.getString(1),
                                                        row.getString(2),
                                                        row.getLong(3),
                                                        row.getLong(4),
                                                        row.getLong(5),
                                                        row.getLong(6),
                                                        row.getLong(7)))
                                .list());
    }

    private static <T> T read(Supplier<T> query) {
        try {
            return query.get();
        } catch (DataAccessException failure) {
            log.warn("ClickHouse 에서 판매자 지표를 읽지 못했다", failure);
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "잠시 후 다시 시도해 주세요.");
        }
    }
}
