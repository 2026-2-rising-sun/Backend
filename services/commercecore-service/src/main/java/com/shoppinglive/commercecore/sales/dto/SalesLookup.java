package com.shoppinglive.commercecore.sales.dto;

import com.shoppinglive.commercecore.sales.entity.SalesStatus;

/**
 * 상품의 단일 SKU에서 읽은 판매가, 표시 상태와 주문 가능 재고.
 *
 * @param productId Shopping 상품 식별자. 호출자가 요청에 쓴 값과 같다
 * @param salesId 판매정보 식별자
 * @param price 판매가 (원)
 * @param status 판매 상태
 * @param available 주문 가능 재고. 결제 대기로 잡혀 있는 {@code reserved} 는 빠진 수량이다
 */
public record SalesLookup(
        Long productId, Long salesId, Long price, SalesStatus status, Integer available) {}
