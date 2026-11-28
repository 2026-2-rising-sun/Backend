package com.shoppinglive.commercecore.sales.entity;

/**
 * 단일 판매 API의 표시 상태. 판매자는 SKU 행을 잠그고 판매 상태를 변경한다. 판매 중인 SKU의 가용 재고가 0이면 조회 시 {@link #SOLD_OUT}으로
 * 표시한다.
 */
public enum SalesStatus {
    /** 필수 정보와 재고를 준비 중. 아직 공개·주문 불가. */
    READY,
    /** 판매 활성. 재고와 수량 검증을 거친 뒤 신규 주문 가능. */
    ON_SALE,
    /** 판매 가능한 재고가 0. 조회는 가능하지만 신규 주문 불가. */
    SOLD_OUT,
    /** 판매자 판단으로 숨김. 공개 목록·방송 상품 영역에서 제외되고 신규 주문 불가. */
    PRIVATE;

    /**
     * 이 상태에서 신규 주문을 받을 수 있는가.
     *
     * <p>{@code ON_SALE}만 신규 주문을 허용한다. 이미 결제 대기 중인 주문은 이 판정과 무관하게 진행된다.
     */
    public boolean canAcceptNewOrder() {
        return this == ON_SALE;
    }

    /**
     * SKU 전환 이전 판매 행에서 허용하던 상태 전이.
     *
     * <pre>
     *   READY    → ON_SALE, PRIVATE
     *   ON_SALE  → PRIVATE, SOLD_OUT (SOLD_OUT 은 시스템 자동)
     *   SOLD_OUT → ON_SALE, PRIVATE
     *   PRIVATE  → ON_SALE, SOLD_OUT (재고 여부로 자동 결정)
     * </pre>
     */
    public boolean canTransitionTo(SalesStatus target) {
        return switch (this) {
            case READY -> target == ON_SALE || target == PRIVATE;
            case ON_SALE -> target == PRIVATE || target == SOLD_OUT;
            case SOLD_OUT -> target == ON_SALE || target == PRIVATE;
            case PRIVATE -> target == ON_SALE || target == SOLD_OUT;
        };
    }

    /**
     * 판매자 요청으로 직접 지정할 수 있는 상태인가.
     *
     * <p>{@code SOLD_OUT} 은 재고 0 인 판매 중 SKU의 표시 상태이고, {@code READY}는 최초 등록 상태다.
     */
    public boolean isSellerChangeable() {
        return this == ON_SALE || this == PRIVATE;
    }
}
