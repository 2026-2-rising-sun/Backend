package com.shoppinglive.commercecore.product.dto;

import com.shoppinglive.commercecore.sales.dto.SalesLookup;

/**
 * 판매자 상품 화면의 표시 상태. SKU가 없으면 {@link #NOT_REGISTERED}, 있으면 조회한 SKU의 판매 상태를 사용한다. {@link #UNKNOWN}은
 * 조회 실패를 나타내는 계약 값이며 로컬 조회에서는 생성하지 않는다.
 */
public enum SalesDisplayStatus {
    NOT_REGISTERED,
    READY,
    ON_SALE,
    SOLD_OUT,
    PRIVATE,
    UNKNOWN;

    /**
     * @param salesInfo {@code null} 이면 미등록 (조회 실패가 아님)
     */
    public static SalesDisplayStatus from(SalesLookup salesInfo) {
        if (salesInfo == null) {
            return NOT_REGISTERED;
        }
        return switch (salesInfo.status()) {
            case READY -> READY;
            case ON_SALE -> ON_SALE;
            case SOLD_OUT -> SOLD_OUT;
            case PRIVATE -> PRIVATE;
        };
    }
}
