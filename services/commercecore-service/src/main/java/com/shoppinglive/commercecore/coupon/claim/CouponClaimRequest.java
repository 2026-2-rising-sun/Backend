package com.shoppinglive.commercecore.coupon.claim;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * 발급 접수 메시지. CommerceCore 안에서만 쓰므로 서비스 사이 계약으로 두지 않는다.
 *
 * @param acceptedAt API가 접수로 답하기 직전 시각. 접수부터 처리까지 걸린 시간을 잰다
 */
public record CouponClaimRequest(String couponId, UUID memberId, Instant acceptedAt) {
    public Map<String, String> toStreamFields() {
        return Map.of(
                "couponId", couponId,
                "memberId", memberId.toString(),
                "acceptedAt", acceptedAt.toString());
    }

    /** 필드가 없거나 형식이 틀리면 예외를 던진다. 워커는 이 메시지를 ACK하지 않아 재시도 뒤 dead 스트림으로 보낸다. */
    public static CouponClaimRequest fromStreamFields(Map<String, String> fields) {
        return new CouponClaimRequest(
                required(fields, "couponId"),
                UUID.fromString(required(fields, "memberId")),
                Instant.parse(required(fields, "acceptedAt")));
    }

    private static String required(Map<String, String> fields, String name) {
        String value = fields.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("쿠폰 신청 메시지에 " + name + "이 없습니다.");
        }
        return value;
    }
}
