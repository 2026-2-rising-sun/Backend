package com.shoppinglive.commercecore.refund.dto;

import java.util.List;

public record RefundCommand(
        String memberId, String orderRef, String idempotencyKey, List<Item> items) {
    public record Item(long orderItemId, int quantity) {}
}
