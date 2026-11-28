package com.shoppinglive.commercecore.sales.dto;

import com.shoppinglive.commercecore.sales.entity.SalesStatus;

/**
 * 상품의 단일 SKU에서 읽은 판매가, 표시 상태와 주문 가능 재고.
 *
 * @param productId CommerceCore 상품 ID
 * @param salesId 기존 판매 API에서 판매 ID로 사용하는 SKU ID
 * @param price 판매가 (원)
 * @param status 판매 상태
 * @param available 주문 가능 재고. 결제 대기로 잡혀 있는 {@code reserved} 는 빠진 수량이다
 */
public record SalesLookup(
        Long productId, Long salesId, Long price, SalesStatus status, Integer available) {}
