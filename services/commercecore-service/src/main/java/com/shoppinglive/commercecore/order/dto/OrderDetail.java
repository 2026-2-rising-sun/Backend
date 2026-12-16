package com.shoppinglive.commercecore.order.dto;

import com.shoppinglive.commercecore.order.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.refund.dto.RefundQuantities;
import java.util.List;

/** 주문에 화면 표시용 상품 정보와 환불 수량을 합친 값이다. */
public record OrderDetail(OrderView order, List<Item> items) {
    /** product는 Catalog에서 불러오지 못하면 null이다. 주문의 금액과 상태는 항상 사용할 수 있다. */
    public record Item(
            OrderView.Item orderItem,
            long productId,
            ProductDisplay product,
            RefundQuantities refundQuantities) {}
}
