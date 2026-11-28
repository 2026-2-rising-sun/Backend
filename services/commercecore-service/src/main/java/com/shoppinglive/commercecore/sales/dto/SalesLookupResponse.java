package com.shoppinglive.commercecore.sales.dto;

import com.shoppinglive.commercecore.sales.entity.SalesStatus;

/**
 * 상품별 단일 SKU의 판매정보를 반환하는 배치 조회 응답.
 *
 * @param productId CommerceCore 상품 ID
 * @param salesId 기존 판매 API에서 판매 ID로 사용하는 SKU ID
 * @param price 원 단위 판매가
 * @param status 가용 재고를 반영한 판매 표시 상태
 * @param available 주문 가능한 수량. 이미 예약된 재고는 제외한다.
 */
public record SalesLookupResponse(
        Long productId, Long salesId, Long price, SalesStatus status, Integer available) {

    public static SalesLookupResponse from(SalesLookup lookup) {
        return new SalesLookupResponse(
                lookup.productId(),
                lookup.salesId(),
                lookup.price(),
                lookup.status(),
                lookup.available());
    }
}
