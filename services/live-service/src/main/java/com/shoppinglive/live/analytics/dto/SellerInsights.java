package com.shoppinglive.live.analytics.dto;

import java.time.LocalDate;
import java.util.List;

/** 판매자 방송 분석(깔때기·묶음·관계) 응답과 필터 값. */
public record SellerInsights(
        LocalDate from,
        LocalDate to,
        Filters filters,
        List<Stage> funnel,
        List<Group> groups,
        Relations relations) {

    public enum ViewerFilter {
        ALL,
        MEMBER,
        GUEST
    }

    public enum GroupBy {
        BROADCAST,
        PRODUCT,
        WEEKDAY,
        HOUR
    }

    public enum FunnelStage {
        ENTER,
        IMPRESSION,
        DETAIL_CLICK,
        BUY_CLICK,
        PURCHASE
    }

    public enum Engagement {
        CHAT,
        LIKE_ONLY,
        NONE
    }

    /** 선택 목록. 조회 기간의 본인 방송과 그 방송에 연결된 본인 상품이며 방송·상품 필터에 따라 줄지 않는다. */
    public record Filters(List<BroadcastOption> broadcasts, List<ProductOption> products) {}

    public record BroadcastOption(long broadcastId, String title) {}

    public record ProductOption(long productId, String name) {}

    public record Stage(FunnelStage stage, long viewers) {}

    public record Group(
            String key,
            String label,
            long viewers,
            long impressions,
            long clicks,
            long buyers,
            long orders,
            long amount) {}

    public record Relations(
            List<WatchTime> watchTime, List<EngagementSegment> engagement, List<Coupon> coupon) {}

    public record WatchTime(String bucket, long viewers, long buyers, double conversionPct) {}

    public record EngagementSegment(
            Engagement segment, long viewers, long buyers, double conversionPct) {}

    public record Coupon(boolean used, long orders, long amount, long avgAmount) {}
}
