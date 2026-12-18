package com.shoppinglive.notification.inbox.entity;

/**
 * 알림을 눌렀을 때 보낼 곳의 종류. 실제 대상은 {@code linkValue} 가 가리킨다.
 *
 * <p>알림 서비스는 다른 도메인의 URL 을 모른다. 어디로 보낼지는 화면이 이 종류와 값으로 판단한다.
 *
 * <p>값은 쓰는 알림이 생길 때 추가한다. 아직 만들지 않은 알림의 종류는 미리 넣지 않는다 — 쓰는 곳 없이 이름만 있으면 그게 계약처럼 굳는다.
 */
public enum NotificationLinkType {

    /** 방송. 값은 방송 ID. */
    BROADCAST,

    /** 주문 상세. 값은 주문번호(PG-UUID). */
    ORDER,

    /** 예전 결제 알림의 주문 상세. 새로 만들지 않고, 이미 저장된 알림을 읽기 위해 남긴다. */
    PAYMENT_GROUP,

    /** 구매자 환불 상세. 값은 주문번호/환불요청ID. */
    REFUND,

    /** 쿠폰함. 값은 쿠폰 ID. */
    COUPON,

    /** 상품 상세. 값은 상품 ID. */
    PRODUCT
}
