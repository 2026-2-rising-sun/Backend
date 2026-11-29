package com.shoppinglive.live.analytics.dto;

/**
 * 방송 한 건의 지표. 시청 지표는 방송 전체 값이고 {@code attributed*}·{@code product*} 는 요청한 판매자 본인 상품만이다. 환불·취소는 빼지
 * 않는다.
 *
 * @param attributedOrders 방송 상품 클릭 후 24시간 안에 결제한 주문 항목 수(last-click)
 * @param productOrders 시청 여부와 무관하게 방송 시간 중 결제한 방송 상품 주문 항목 수
 */
public record Metrics(
        long enterCount,
        long viewerCount,
        long likeCount,
        long chatCount,
        long avgWatchSeconds,
        long alertCount,
        long shareCount,
        long attributedAmount,
        long attributedOrders,
        long attributedQuantity,
        long productAmount,
        long productOrders,
        long productQuantity) {}
