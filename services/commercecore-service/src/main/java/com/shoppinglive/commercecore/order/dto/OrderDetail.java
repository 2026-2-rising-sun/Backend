package com.shoppinglive.commercecore.order.dto;

import com.shoppinglive.commercecore.order.client.catalog.ProductDisplay;
import java.util.Map;

/** 상품 정보를 불러오지 못한 SKU는 productsBySkuId에 없다. 주문의 금액과 상태는 항상 사용할 수 있다. */
public record OrderDetail(OrderView order, Map<Long, ProductDisplay> productsBySkuId) {}
