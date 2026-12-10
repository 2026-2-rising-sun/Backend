package com.shoppinglive.catalog.experiment;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 상품 카드 문구 A/B 배정 (ADR 0482 초안). 같은 실험 키와 같은 사람 ID 는 언제, 어느 서버에서 계산해도 같은 그룹이다.
 *
 * <p>{@code 실험 키 + ":" + 사람 ID} 를 SHA-256 으로 해시해 앞 8바이트를 0~9999 칸으로 나눈다. 칸 번호가 A 비율(%) × 100 보다 작으면
 * A 다. 결과를 저장하지 않는다.
 */
@Component
public class CopyExperimentAssigner {
    static final int BUCKETS = 10_000;

    public enum Group {
        A,
        B
    }

    private final int aPercent;

    public CopyExperimentAssigner(@Value("${catalog.experiments.copy.a-percent:50}") int aPercent) {
        if (aPercent < 0 || aPercent > 100) {
            throw new IllegalArgumentException("A 비율은 0~100 이어야 합니다: " + aPercent);
        }
        this.aPercent = aPercent;
    }

    public Group assign(String experimentKey, String subjectId) {
        return bucket(experimentKey, subjectId) < aPercent * (BUCKETS / 100) ? Group.A : Group.B;
    }

    /** 0 이상 {@link #BUCKETS} 미만의 칸 번호. */
    static int bucket(String experimentKey, String subjectId) {
        byte[] hash = sha256((experimentKey + ":" + subjectId).getBytes(StandardCharsets.UTF_8));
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
