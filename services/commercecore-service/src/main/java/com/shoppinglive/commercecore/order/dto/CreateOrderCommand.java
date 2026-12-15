package com.shoppinglive.commercecore.order.dto;

import java.util.List;
import java.util.UUID;
import org.springframework.util.Assert;

public record CreateOrderCommand(
        UUID memberId,
        String requestKey,
        boolean cartOrder,
        List<Item> items,
        long expectedAmount) {
    private static final int MAX_REQUEST_KEY_LENGTH = 128;

    /** 같은 키의 재전송은 품목이 달라도 최초 주문을 반환하므로 품목은 여기서 검증하지 않는다. */
    public CreateOrderCommand {
        Assert.notNull(memberId, "회원 ID가 필요합니다.");
        if (requestKey == null
                || requestKey.isBlank()
                || requestKey.length() > MAX_REQUEST_KEY_LENGTH) {
            throw new IllegalArgumentException("주문 키가 올바르지 않습니다.");
        }
    }

    public record Item(long skuId, int productVersion, int quantity, String memberCouponId) {}
}
