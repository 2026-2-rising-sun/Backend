package com.shoppinglive.live.analytics.entity;

/**
 * {@code broadcast_interaction.type} 의 값. {@link #PROMOTION_CLAIM} 은 서버가 쿠폰 발급을 확인했을 때만 남긴다.
 * 상품·프로모션 접두어가 없는 유형은 방송 자체에 대한 행동이다.
 */
public enum InteractionType {
    PRODUCT_IMPRESSION,
    PRODUCT_DETAIL_CLICK,
    PRODUCT_BUY_CLICK,
    PROMOTION_IMPRESSION,
    PROMOTION_CLICK,
    PROMOTION_CLOSE,
    PROMOTION_CLAIM,
    BROADCAST_ENTER,
    SHARE,
    ALERT_SUBSCRIBE,
    ALERT_UNSUBSCRIBE;

    public boolean isProduct() {
        return name().startsWith("PRODUCT_");
    }

    public boolean isPromotion() {
        return name().startsWith("PROMOTION_");
    }

    /** 알림 설정 수는 회원별 마지막 상태로 세므로 로그인 회원의 요청만 의미가 있다. */
    public boolean requiresMember() {
        return name().startsWith("ALERT_");
    }
}
