package com.shoppinglive.commercecore.coupon.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 쿠폰 비교군 지정 (ADR 0484 초안). 비교군 회원은 새 쿠폰을 받지 못한다. 기본 비율은 0(꺼짐)이다.
 *
 * <p>{@code 비교군 키 + ":" + 회원 ID} 를 SHA-256 으로 해시해 앞 8바이트(부호 없는 big-endian)를 0~9999 칸으로 나눈다. 칸 번호가
 * 비율(%) × 100 보다 작으면 비교군이다. 회원 ID는 JWT sub 그대로인 소문자 UUID 문자열이다. catalog 의 {@code
 * CopyExperimentAssigner} 와 같은 계산이라 Infra ClickHouse 에서도 같은 값을 만든다. 결과를 저장하지 않는다.
 */
@Component
public class CouponHoldout {
    static final int BUCKETS = 10_000;

    private final String key;
    private final int percent;

    public CouponHoldout(
            @Value("${commercecore.coupons.holdout.key:coupon-holdout-v1}") String key,
            @Value("${commercecore.coupons.holdout.percent:0}") int percent) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("쿠폰 비교군 키가 비어 있습니다.");
        }
        if (percent < 0 || percent > 100) {
            throw new IllegalArgumentException("쿠폰 비교군 비율은 0~100 이어야 합니다: " + percent);
        }
        this.key = key;
        this.percent = percent;
    }

    /** 비교군이 없는 설정. 비교군과 무관한 테스트에서 쓴다. */
    static CouponHoldout disabled() {
        return new CouponHoldout("coupon-holdout-disabled", 0);
    }

    /** 비율 0(기본, 꺼짐)이면 해시를 계산하지 않고 항상 false 다. */
    public boolean contains(String memberId) {
        if (percent == 0) {
            return false;
        }
        return bucket(key, memberId) < percent * (BUCKETS / 100);
    }

    /** 0 이상 {@link #BUCKETS} 미만의 칸 번호. */
    static int bucket(String key, String memberId) {
        byte[] hash = sha256((key + ":" + memberId).getBytes(StandardCharsets.UTF_8));
        return (int) Long.remainderUnsigned(ByteBuffer.wrap(hash, 0, 8).getLong(), BUCKETS);
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 을 사용할 수 없습니다.", e);
        }
    }
}
