package com.shoppinglive.commercecore.coupon.claim;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.common.kafka.ContractViolationException;
import java.time.Instant;
import java.util.UUID;

/**
 * 발급 접수 메시지. CommerceCore 안에서만 쓰므로 {@code contracts/events/}에 두지 않는다.
 *
 * @param acceptedAt API가 접수로 답하기 직전 시각. 접수부터 처리까지 걸린 시간을 잰다.
 */
public record CouponClaimRequest(String couponId, UUID memberId, Instant acceptedAt) {
    public String toJson(ObjectMapper objectMapper) {
        try {
            return objectMapper.writeValueAsString(this);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("쿠폰 발급 접수 메시지를 만들 수 없습니다.", failure);
        }
    }

    /**
     * 형식이 틀린 메시지는 다시 읽어도 같으므로 {@link JsonProcessingException}이나 {@link ContractViolationException}을
     * 그대로 던져 재시도 없이 DLT로 보낸다.
     */
    public static CouponClaimRequest fromJson(ObjectMapper objectMapper, String json)
            throws JsonProcessingException {
        if (json == null) {
            throw new ContractViolationException("쿠폰 발급 접수 메시지 본문이 없습니다.");
        }
        CouponClaimRequest request = objectMapper.readValue(json, CouponClaimRequest.class);
        if (request.couponId() == null
                || request.couponId().isBlank()
                || request.memberId() == null
                || request.acceptedAt() == null) {
            throw new ContractViolationException("쿠폰 발급 접수 메시지에 필수 값이 없습니다.");
        }
        return request;
    }
}
