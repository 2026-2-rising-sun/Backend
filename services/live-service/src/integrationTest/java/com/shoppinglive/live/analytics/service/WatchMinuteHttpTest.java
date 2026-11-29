package com.shoppinglive.live.analytics.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shoppinglive.common.security.test.JwtTestTokens;
import com.shoppinglive.live.broadcast.dto.BroadcastInput;
import com.shoppinglive.live.broadcast.repository.BroadcastRepository;
import com.shoppinglive.live.broadcast.service.BroadcastService;
import com.shoppinglive.live.security.LiveSecuritySupport;
import com.shoppinglive.live.viewer.dto.ViewerTotal;
import com.shoppinglive.live.viewer.service.ViewerPresenceService;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 기본 테스트에는 Redis 가 없으므로 집계 성공을 대신하고, 그 뒤의 시청 분 기록을 H2 에서 검증한다. */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("heartbeat 시청 분 기록")
class WatchMinuteHttpTest extends LiveSecuritySupport {
    @Autowired MockMvc mvc;
    @Autowired BroadcastService broadcasts;
    @Autowired JdbcTemplate jdbc;
    @Autowired MeterRegistry meters;
    @MockitoBean ViewerPresenceService viewers;
    @MockitoSpyBean BroadcastRepository broadcastRepository;

    @BeforeEach
    void presenceSucceeds() {
        when(viewers.heartbeat(anyLong(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> new ViewerTotal(call.getArgument(0), 3, Instant.now(), 60));
    }

    private long liveSince(Instant startedAt) {
        String name = UUID.randomUUID().toString();
        long id =
                broadcasts
                        .register(
                                JwtTestTokens.SELLER,
                                name,
                                new BroadcastInput(
                                        name,
                                        Instant.now(),
                                        "arn:aws:ivs:channel/" + name,
                                        "https://example.live-video.net/" + name))
                        .getId();
        jdbc.update(
                "UPDATE broadcast SET status = 'LIVE', started_at = ? WHERE id = ?",
                Timestamp.from(startedAt),
                id);
        return id;
    }

    private MockHttpServletRequestBuilder heartbeat(long id, UUID viewer) {
        return post("/v1/broadcasts/{id}/viewers/heartbeat", id)
                .contentType("application/json")
                .content("{\"viewerId\":\"" + viewer + "\"}");
    }

    private int rows(long id) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM viewer_watch_minute WHERE broadcast_id = ?",
                Integer.class,
                id);
    }

    @Test
    @DisplayName("같은 분의 반복 heartbeat는 한 행이고 시작 후 경과 분과 토큰의 회원 ID를 남긴다")
    void recordsOneRowPerViewerMinute() throws Exception {
        long id = liveSince(Instant.now().minusSeconds(5 * 60 + 10));
        UUID loggedInViewer = UUID.randomUUID();
        for (int i = 0; i < 3; i++)
            mvc.perform(heartbeat(id, loggedInViewer).header("Authorization", userBearer()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(3));
        UUID anonymous = UUID.randomUUID();
        mvc.perform(heartbeat(id, anonymous)).andExpect(status().isOk());

        assertThat(rows(id)).isEqualTo(2);
        var memberRow =
                jdbc.queryForMap(
                        "SELECT minute_offset, member_id FROM viewer_watch_minute WHERE broadcast_id = ? AND viewer_id = ?",
                        id,
                        loggedInViewer);
        // 실행 지연으로 분 경계를 넘을 수 있어 5분 또는 6분을 허용한다.
        assertThat((Integer) memberRow.get("minute_offset")).isBetween(5, 6);
        assertThat(memberRow.get("member_id")).isEqualTo(JwtTestTokens.MEMBER_A);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT member_id FROM viewer_watch_minute WHERE broadcast_id = ? AND viewer_id = ?",
                                String.class,
                                id,
                                anonymous))
                .isNull();
    }

    @Test
    @DisplayName("시청 분 기록이 실패해도 heartbeat는 시청자 수를 그대로 응답하고 실패 지표를 올린다")
    void recordingFailureDoesNotBreakHeartbeat() throws Exception {
        long id = liveSince(Instant.now());
        doThrow(new DataAccessResourceFailureException("테스트 장애"))
                .when(broadcastRepository)
                .findById(eq(id));
        double before = failures();

        mvc.perform(heartbeat(id, UUID.randomUUID()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3));

        assertThat(rows(id)).isZero();
        assertThat(failures()).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("시작 시각이 없는 방송은 시청 분을 기록하지 않는다")
    void skipsBroadcastWithoutStartTime() throws Exception {
        long id = liveSince(Instant.now());
        jdbc.update("UPDATE broadcast SET started_at = NULL WHERE id = ?", id);
        mvc.perform(heartbeat(id, UUID.randomUUID())).andExpect(status().isOk());
        assertThat(rows(id)).isZero();
    }

    private double failures() {
        var counter =
                meters.find(EngagementRecorder.WRITE_FAILURES)
                        .tag("kind", "watch_minute")
                        .counter();
        return counter == null ? 0 : counter.count();
    }
}
