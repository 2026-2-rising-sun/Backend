package com.shoppinglive.commercecore.order.entity;

import com.shoppinglive.commercecore.sales.entity.SalesStatus;

/**
 * 조회 시점의 가격과 재고로 계산한 단일 상품 주문 미리보기. 재고는 실제 주문을 생성할 때 다시 확인하고 예약한다.
 *
 * @param productId CommerceCore 상품 식별자
 * @param salesId 기존 호환 이름. 현재 단일 SKU 조회가 확인한 SKU 식별자
 * @param productName 조회 시점 상품명. 주문이 만들어지면 그 시점 값이 주문에 스냅샷으로 남는다
 * @param unitPrice 조회 시점 단가 (원)
 * @param quantity 확인을 요청한 수량
 * @param totalAmount {@code unitPrice × quantity}
 * @param available 주문 가능 재고 (배정분 제외)
 * @param salesStatus 조회 시점 판매 상태
 * @param orderable 이 수량으로 주문 생성까지 진행할 수 있는가
 * @param reason 주문할 수 없는 사유. {@code orderable} 이면 {@code null}
 */
public record OrderCheckout(
        Long productId,
        Long salesId,
        String productName,
        long unitPrice,
        int quantity,
        long totalAmount,
        int available,
        SalesStatus salesStatus,
        boolean orderable,
        Reason reason) {

    /** LegacyOrderSkuService가 선택한 실제 SKU를 명시적인 이름으로 제공한다. */
    public Long skuId() {
        return salesId;
    }

    /** 미리보기 시점에 이 수량을 주문할 수 없는 이유. */
    public enum Reason {
        /** 판매 준비·비공개 등 신규 주문을 받지 않는 상태. */
        NOT_ON_SALE,
        /** 품절이거나, 판매 중이지만 주문 가능 재고가 0. */
        SOLD_OUT,
        /** 요청 수량이 주문 가능 재고보다 많다. */
        EXCEEDS_STOCK
    }

    /**
     * 판매 상태와 재고를 보고 주문 가능 여부를 판정한다.
     *
     * <p>판정 순서가 곧 사용자에게 보여줄 안내의 우선순위다. 비공개 상품에 "재고 부족" 이라고 안내하면 곧 재입고될 것처럼 읽히므로 상태를 먼저 본다.
     */
    public static OrderCheckout of(
            Long productId,
            Long salesId,
            String productName,
            long unitPrice,
            int quantity,
            int available,
            SalesStatus salesStatus) {

        Reason reason = resolveReason(quantity, available, salesStatus);
        return new OrderCheckout(
                productId,
                salesId,
                productName,
                unitPrice,
                quantity,
                OrderAmounts.total(unitPrice, quantity),
                available,
                salesStatus,
                reason == null,
                reason);
    }

    private static Reason resolveReason(int quantity, int available, SalesStatus salesStatus) {
        if (salesStatus == SalesStatus.SOLD_OUT) {
            return Reason.SOLD_OUT;
        }
        if (!salesStatus.canAcceptNewOrder()) {
            return Reason.NOT_ON_SALE;
        }
        if (available == 0) {
            // 재고가 0 인데 아직 SOLD_OUT 으로 전이되지 않은 찰나. 사용자에겐 품절이 맞다.
            return Reason.SOLD_OUT;
        }
        if (quantity > available) {
            return Reason.EXCEEDS_STOCK;
        }
        return null;
    }
}
