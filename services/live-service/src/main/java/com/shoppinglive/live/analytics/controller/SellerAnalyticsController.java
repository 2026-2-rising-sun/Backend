package com.shoppinglive.live.analytics.controller;

import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.security.AuthenticatedUser;
import com.shoppinglive.live.analytics.dto.SellerBroadcastStats;
import com.shoppinglive.live.analytics.dto.SellerInsights;
import com.shoppinglive.live.analytics.dto.SellerInsights.GroupBy;
import com.shoppinglive.live.analytics.dto.SellerInsights.ViewerFilter;
import com.shoppinglive.live.analytics.service.SellerBroadcastStatsService;
import com.shoppinglive.live.analytics.service.SellerInsightsService;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 판매자 콘솔 방송 통계. 방송 범위는 JWT 의 판매자, 매출 범위는 Bearer 를 그대로 전달한 CommerceCore 본인 상품이다. */
@RestController
@RequestMapping("/v1/seller/analytics")
public class SellerAnalyticsController {
    private final SellerBroadcastStatsService broadcasts;
    private final SellerInsightsService insights;

    public SellerAnalyticsController(
            SellerBroadcastStatsService broadcasts, SellerInsightsService insights) {
        this.broadcasts = broadcasts;
        this.insights = insights;
    }

    @GetMapping("/broadcasts")
    public ApiResponse<SellerBroadcastStats.Page> list(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @RequestHeader("Authorization") String authorization,
            @RequestParam(required = false) String query,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(broadcasts.list(seller.memberId(), authorization, query, page, size));
    }

    @GetMapping("/broadcasts/{id}")
    public ApiResponse<SellerBroadcastStats.Detail> detail(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @RequestHeader("Authorization") String authorization,
            @PathVariable long id) {
        return ApiResponse.ok(broadcasts.detail(seller.memberId(), authorization, id));
    }

    @GetMapping("/insights")
    public ApiResponse<SellerInsights> insights(
            @AuthenticationPrincipal AuthenticatedUser seller,
            @RequestHeader("Authorization") String authorization,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @RequestParam(required = false) Long broadcastId,
            @RequestParam(required = false) Long productId,
            @RequestParam(defaultValue = "ALL") ViewerFilter viewer,
            @RequestParam(defaultValue = "BROADCAST") GroupBy groupBy) {
        return ApiResponse.ok(
                insights.insights(
                        seller.memberId(),
                        authorization,
                        new SellerInsightsService.Query(
                                from, to, broadcastId, productId, viewer, groupBy)));
    }
}
