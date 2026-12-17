package com.shoppinglive.commercecore.refund.dto;

import java.util.List;
import java.util.UUID;
import org.springframework.util.Assert;

public record RefundCommand(
        UUID memberId, String orderRef, String idempotencyKey, List<Item> items) {
    public RefundCommand {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");
    }

    public record Item(long orderItemId, int quantity) {}
}
