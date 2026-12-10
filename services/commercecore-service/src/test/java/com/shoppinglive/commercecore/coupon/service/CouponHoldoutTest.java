package com.shoppinglive.commercecore.coupon.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CouponHoldoutTest {
    private static final String KEY = "coupon-holdout-v1";
    private static final String HOLDOUT_FAR = "00000000-0000-4000-8000-000000000000";
    private static final String HOLDOUT_EDGE = "00000000-0000-4000-8000-000000000011";
    private static final String REST = "11111111-1111-4111-8111-111111111111";

    @Test
    @DisplayName("칸 번호는 ADR 0484 예시와 같아 ClickHouse 에서도 같은 값을 만든다")
    void bucketMatchesAdrVectors() {
        // 기대값은 Python hashlib.sha256 으로 따로 계산했다. ADR 0484 의 예시 표와 같아야 한다.
        assertThat(CouponHoldout.bucket(KEY, HOLDOUT_FAR)).isEqualTo(491);
        assertThat(CouponHoldout.bucket(KEY, HOLDOUT_EDGE)).isEqualTo(988);
        assertThat(CouponHoldout.bucket(KEY, REST)).isEqualTo(7976);
    }

    @Test
    @DisplayName("비율 0(기본, 꺼짐)이면 비교군 칸의 회원도 비교군이 아니다")
    void zeroPercentHoldsOutNobody() {
        var off = new CouponHoldout(KEY, 0);
        assertThat(off.contains(HOLDOUT_FAR)).isFalse();
        assertThat(off.contains(HOLDOUT_EDGE)).isFalse();
        assertThat(off.contains(REST)).isFalse();
    }

    @Test
    @DisplayName("10%로 켜면 칸 번호가 1000보다 작은 회원만 비교군이다")
    void tenPercentSplitsAtThousand() {
        var holdout = new CouponHoldout(KEY, 10);
        assertThat(holdout.contains(HOLDOUT_FAR)).isTrue();
        assertThat(holdout.contains(HOLDOUT_EDGE)).isTrue();
        assertThat(holdout.contains(REST)).isFalse();
        assertThat(new CouponHoldout(KEY, 9).contains(HOLDOUT_EDGE)).isFalse();
    }

    @Test
    @DisplayName("키가 바뀌면 같은 회원도 다시 배정된다")
    void keyChangesAssignment() {
        assertThat(CouponHoldout.bucket("coupon-holdout-v2", HOLDOUT_FAR))
                .isNotEqualTo(CouponHoldout.bucket(KEY, HOLDOUT_FAR));
    }

    @ParameterizedTest
    @ValueSource(ints = {10, 30})
    @DisplayName("무작위 회원 10,000명의 비교군 비율은 설정 비율의 ±2% 안이다")
    void splitFollowsConfiguredPercent(int percent) {
        var holdout = new CouponHoldout(KEY, percent);
        var random = new Random(percent);
        int held = 0;
        for (int i = 0; i < 10_000; i++) {
            if (holdout.contains(new UUID(random.nextLong(), random.nextLong()).toString())) {
                held++;
            }
        }
        assertThat(held / 100.0).isBetween(percent - 2.0, percent + 2.0);
    }

    @Test
    @DisplayName("비율 0이면 아무도 비교군이 아니고 범위 밖 비율이나 빈 키는 기동을 막는다")
    void edgeSettings() {
        assertThat(new CouponHoldout(KEY, 0).contains(HOLDOUT_FAR)).isFalse();
        assertThat(CouponHoldout.disabled().contains(HOLDOUT_FAR)).isFalse();
        assertThat(new CouponHoldout(KEY, 100).contains(REST)).isTrue();
        assertThatThrownBy(() -> new CouponHoldout(KEY, 101))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CouponHoldout(KEY, -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CouponHoldout(" ", 10))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
