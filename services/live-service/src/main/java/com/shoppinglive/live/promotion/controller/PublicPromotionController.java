package com.shoppinglive.live.promotion.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.common.core.ApiResponse;
import com.shoppinglive.common.security.AuthenticatedUser;
import com.shoppinglive.live.analytics.service.EngagementRecorder;
import com.shoppinglive.live.promotion.dto.PublicPromotionResponse;
import com.shoppinglive.live.promotion.service.CouponPromotionService;
import com.shoppinglive.live.promotion.service.PromotionService;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 시청자용 공개 조회. 현재 OPEN 인 프로모션만 보여준다. */
@RestController
@RequestMapping("/v1/broadcasts/{broadcastId}/promotions")
public class PublicPromotionController {

    private final PromotionService service;
    private final CouponPromotionService coupons;
    private final ObjectMapper objectMapper;
    private final EngagementRecorder engagement;

    public PublicPromotionController(
            final PromotionService service,
            final ObjectMapper objectMapper,
            CouponPromotionService coupons,
            EngagementRecorder engagement) {
        this.service = service;
        this.coupons = coupons;
        this.objectMapper = objectMapper;
        this.engagement = engagement;
    }

    @PostMapping("/{promotionId}/claims")
    public ResponseEntity<ApiResponse<JsonNode>> claim(
            @PathVariable long broadcastId,
            @PathVariable long promotionId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader("Authorization") String authorization) {
        var claim = coupons.claim(broadcastId, promotionId, authorization);
        // 200 은 이미 받은 쿠폰의 기존 결과라 새 발급(201)만 방송 쿠폰 발급으로 센다.
        if (claim.status() == HttpStatus.CREATED.value())
            engagement.recordPromotionClaim(broadcastId, promotionId, user.memberId());
        return ResponseEntity.status(claim.status()).body(ApiResponse.ok(claim.data()));
    }

    @GetMapping
    public ApiResponse<List<PublicPromotionResponse>> list(@PathVariable final long broadcastId) {
        final List<PublicPromotionResponse> items =
                service.listOpen(broadcastId).stream()
                        .map(promotion -> PublicPromotionResponse.from(promotion, objectMapper))
                        .toList();
        return ApiResponse.ok(items);
    }
}
