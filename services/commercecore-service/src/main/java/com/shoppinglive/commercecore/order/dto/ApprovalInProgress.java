package com.shoppinglive.commercecore.order.dto;

import java.time.Instant;

/** 결과를 기다리는 승인 시도. resultDeadline은 시도마다 달라 늦게 온 이전 시도의 응답을 구분하는 데도 쓴다. */
public record ApprovalInProgress(long orderId, String orderNumber, Instant resultDeadline) {}
