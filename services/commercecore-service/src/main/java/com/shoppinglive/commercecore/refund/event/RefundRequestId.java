package com.shoppinglive.commercecore.refund.event;

import com.shoppinglive.common.kafka.ContractViolationException;

/**
 * Payment와 주고받는 고객 환불 요청 ID.
 *
 * <p>Payment가 PG 멱등 키로도 쓴다. DB를 초기화해 번호가 다시 시작해도 이전 환불과 겹치지 않도록 주문번호를 함께 넣는다.
 */
record RefundRequestId(String orderNumber, long requestId) {
    private static final String PREFIX = "refund-";

    static boolean isCustomerRefund(String value) {
        return value.startsWith(PREFIX);
    }

    static RefundRequestId parse(String value) {
        // 주문번호에도 하이픈이 있으므로 마지막 하이픈에서 나눈다.
        int separator = value.lastIndexOf('-');
        if (!isCustomerRefund(value) || separator <= PREFIX.length()) {
            throw new ContractViolationException("고객 환불 요청 ID 형식이 다릅니다.");
        }
        try {
            return new RefundRequestId(
                    value.substring(PREFIX.length(), separator),
                    Long.parseLong(value.substring(separator + 1)));
        } catch (NumberFormatException malformed) {
            throw new ContractViolationException("고객 환불 요청 ID 형식이 다릅니다.", malformed);
        }
    }

    String value() {
        return PREFIX + orderNumber + "-" + requestId;
    }
}
