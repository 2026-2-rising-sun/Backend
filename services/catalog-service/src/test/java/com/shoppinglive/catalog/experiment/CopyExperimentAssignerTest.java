package com.shoppinglive.catalog.experiment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shoppinglive.catalog.experiment.CopyExperimentAssigner.Group;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CopyExperimentAssignerTest {
    private static final String KEY = "benefit-label-v1";

    @Test
    @DisplayName("같은 사람은 몇 번을 물어도, 새 인스턴스에서 물어도 같은 그룹이다")
    void sameSubjectAlwaysGetsSameGroup() {
        var random = new Random(482);
        for (int i = 0; i < 1_000; i++) {
            String subject = new UUID(random.nextLong(), random.nextLong()).toString();
            Group first = new CopyExperimentAssigner(50).assign(KEY, subject);
            for (int repeat = 0; repeat < 3; repeat++) {
                assertThat(new CopyExperimentAssigner(50).assign(KEY, subject)).isEqualTo(first);
            }
        }
    }

    @Test
    @DisplayName("칸 번호는 SHA-256 앞 8바이트로 정해져 다른 프로세스나 언어에서도 같은 값이 나온다")
    void bucketMatchesIndependentSha256() {
        // 기대값은 Python hashlib.sha256 으로 따로 계산했다.
        assertThat(CopyExperimentAssigner.bucket(KEY, "visitor-1")).isEqualTo(9595);
        assertThat(CopyExperimentAssigner.bucket(KEY, "00000000-0000-4000-8000-000000000001"))
                .isEqualTo(13);
        assertThat(CopyExperimentAssigner.bucket("benefit-label-v2", "visitor-1")).isEqualTo(2610);
    }

    @ParameterizedTest
    @ValueSource(ints = {50, 30, 90})
    @DisplayName("무작위 사람 10,000명의 A 비율은 설정 비율의 ±2% 안이다")
    void splitFollowsConfiguredRatio(int aPercent) {
        var assigner = new CopyExperimentAssigner(aPercent);
        var random = new Random(aPercent);
        int a = 0;
        for (int i = 0; i < 10_000; i++) {
            String subject = new UUID(random.nextLong(), random.nextLong()).toString();
            if (assigner.assign(KEY, subject) == Group.A) a++;
        }
        assertThat(a / 100.0).isBetween(aPercent - 2.0, aPercent + 2.0);
    }

    @Test
    @DisplayName("비율이 0이면 모두 B, 100이면 모두 A이고 범위 밖 비율은 기동을 막는다")
    void edgeRatios() {
        assertThat(
                        new CopyExperimentAssigner(0)
                                .assign(KEY, "00000000-0000-4000-8000-000000000001"))
                .isEqualTo(Group.B);
        assertThat(new CopyExperimentAssigner(100).assign(KEY, "visitor-1")).isEqualTo(Group.A);
        assertThatThrownBy(() -> new CopyExperimentAssigner(101))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CopyExperimentAssigner(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
