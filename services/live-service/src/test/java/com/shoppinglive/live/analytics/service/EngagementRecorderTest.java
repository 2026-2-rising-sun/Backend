package com.shoppinglive.live.analytics.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shoppinglive.live.broadcast.repository.BroadcastProductRepository;
import com.shoppinglive.live.broadcast.repository.BroadcastRepository;
import com.shoppinglive.live.promotion.repository.BroadcastPromotionRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

class EngagementRecorderTest {
    @Test
    @DisplayName("쿠폰 발급 기록이 실패해도 예외를 내지 않고 promotion_claim 실패 지표만 올린다")
    void promotionClaimFailureIsOnlyCounted() {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(Object[].class)))
                .thenThrow(new DataAccessResourceFailureException("테스트 장애"));
        var meters = new SimpleMeterRegistry();
        var recorder =
                new EngagementRecorder(
                        mock(BroadcastRepository.class),
                        mock(BroadcastProductRepository.class),
                        mock(BroadcastPromotionRepository.class),
                        jdbc,
                        meters);

        assertThatCode(() -> recorder.recordPromotionClaim(1L, 2L, "member"))
                .doesNotThrowAnyException();

        assertThat(
                        meters.counter(EngagementRecorder.WRITE_FAILURES, "kind", "promotion_claim")
                                .count())
                .isEqualTo(1);
    }
}
