package com.shoppinglive.commercecore.order.dto;

import com.shoppinglive.commercecore.order.entity.Order;

/** declineMessage는 이번 요청이 거절됐고 Payment가 사유를 보냈을 때만 있다. */
public record OrderApproval(Order.Status status, String declineMessage) {}
