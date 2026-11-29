package com.shoppinglive.live.analytics.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** 테이블 정의만 맡는다. 같은 분의 중복 heartbeat 를 버리는 저장은 {@code ON CONFLICT} SQL 로 한다. */
@Entity
@Table(name = "viewer_watch_minute")
@IdClass(ViewerWatchMinute.Key.class)
public class ViewerWatchMinute {
    @Id
    @Column(name = "broadcast_id", nullable = false)
    private Long broadcastId;

    @Id
    @Column(name = "viewer_id", nullable = false)
    private UUID viewerId;

    @Id
    @Column(name = "minute_offset", nullable = false)
    private Integer minuteOffset;

    @Column(name = "member_id", length = 36)
    private String memberId;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    protected ViewerWatchMinute() {}

    public static class Key implements Serializable {
        public Long broadcastId;
        public UUID viewerId;
        public Integer minuteOffset;

        public Key() {}

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Key key)) {
                return false;
            }
            return Objects.equals(broadcastId, key.broadcastId)
                    && Objects.equals(viewerId, key.viewerId)
                    && Objects.equals(minuteOffset, key.minuteOffset);
        }

        @Override
        public int hashCode() {
            return Objects.hash(broadcastId, viewerId, minuteOffset);
        }
    }
}
