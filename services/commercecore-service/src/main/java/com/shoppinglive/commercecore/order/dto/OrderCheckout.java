package com.shoppinglive.commercecore.order.dto;

import com.shoppinglive.commercecore.order.entity.Order;

/** PENDING이 아니면 결제창을 열 수 없는 주문이며 paymentWindow는 null이다. */
public record OrderCheckout(Order.Status status, PaymentWindow paymentWindow) {}
