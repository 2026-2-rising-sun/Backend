package com.shoppinglive.commercecore.order.dto;

/** 브라우저가 PG 결제창을 열 때 쓰는 값이다. 주문에 저장하지 않는다. */
public record PaymentWindow(String pgOrderId, String pgProvider, long amount) {}
