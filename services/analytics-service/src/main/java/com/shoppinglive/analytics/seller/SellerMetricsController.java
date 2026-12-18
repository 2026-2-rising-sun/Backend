package com.shoppinglive.analytics.seller;

import com.shoppinglive.analytics.seller.SellerMetricsReader.CouponPerformance;
import com.shoppinglive.analytics.seller.SellerMetricsReader.SalesSummary;
import com.shoppinglive.analytics.seller.SellerMetricsReader.SkuRanking;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.common.security.AuthenticatedUser;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 판매자가 자기 상품의 매출, SKU 순위, 쿠폰 성과를 본다. 판매자 ID 는 토큰에서만 읽는다. from, to 는 한국 날짜이고 둘 다 포함한다. */
@RestController
@RequestMapping("/v1/seller")
public class SellerMetricsController {
    static final int MAX_DAYS = 92;

    private final SellerMetricsReader reader;

    public SellerMetricsController(SellerMetricsReader reader) {
        this.reader = reader;
    }

    @GetMapping("/sales-summary")
    public ApiResponse<SalesSummary> salesSummary(
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @AuthenticationPrincipal AuthenticatedUser seller) {
        checkPeriod(from, to);
        return ApiResponse.ok(reader.salesSummary(seller.memberId(), from, to));
    }

    @GetMapping("/sku-rankings")
    public ApiResponse<List<SkuRanking>> skuRankings(
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @AuthenticationPrincipal AuthenticatedUser seller) {
        checkPeriod(from, to);
        return ApiResponse.ok(reader.skuRankings(seller.memberId(), from, to));
    }

    @GetMapping("/coupon-performance")
    public ApiResponse<List<CouponPerformance>> couponPerformance(
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @AuthenticationPrincipal AuthenticatedUser seller) {
        checkPeriod(from, to);
        return ApiResponse.ok(reader.couponPerformance(seller.memberId(), from, to));
    }

    private static void checkPeriod(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "from 은 to 보다 늦을 수 없습니다.");
        }
        if (ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "기간은 92일 이하여야 합니다.");
        }
    }
}
