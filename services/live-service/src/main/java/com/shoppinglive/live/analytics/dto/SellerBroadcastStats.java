package com.shoppinglive.live.analytics.dto;

import com.shoppinglive.live.broadcast.entity.BroadcastStatus;
import java.time.Instant;
import java.util.List;

/** 판매자 방송 통계 목록·상세 응답. */
public final class SellerBroadcastStats {
    private SellerBroadcastStats() {}

    /** {@code latest}·{@code previous} 는 검색어·페이지와 무관한 최근 종료 방송 두 건이다. */
    public record Page(
            Highlight latest,
            Highlight previous,
            List<Item> items,
            int page,
            int size,
            long totalElements,
            int totalPages) {}

    public record Highlight(
            long broadcastId, String title, Instant startedAt, Instant endedAt, Metrics metrics) {}

    public record Item(
            long broadcastId,
            String title,
            BroadcastStatus status,
            Instant startedAt,
            Instant endedAt,
            long enterCount,
            String thumbnailId) {}

    public record Detail(
            Header broadcast, Metrics metrics, List<Product> products, List<Retention> retention) {}

    public record Header(
            long broadcastId,
            String title,
            BroadcastStatus status,
            Instant startedAt,
            Instant endedAt) {}

    public record Product(
            long productId,
            String name,
            long attributedAmount,
            long attributedOrders,
            long attributedQuantity,
            long productAmount,
            long productOrders,
            long productQuantity,
            long impressions,
            long detailClicks,
            long buyClicks) {}

    /** {@code minute} 분 넘게 시청한 시청 수(브라우저 단위). */
    public record Retention(int minute, long viewers) {}
}
