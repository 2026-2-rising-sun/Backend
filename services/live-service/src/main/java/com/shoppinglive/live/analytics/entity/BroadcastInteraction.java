package com.shoppinglive.live.analytics.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** 테이블 정의만 맡는다. 기록은 {@code EngagementRecorder} 의 SQL 로 한다. */
@Entity
@Table(name = "broadcast_interaction")
public class BroadcastInteraction {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "broadcast_id", nullable = false)
    private Long broadcastId;

    @Column(name = "viewer_id")
    private UUID viewerId;

    @Column(name = "member_id", length = 36)
    private String memberId;

    @Column(name = "type", nullable = false, length = 32)
    private String type;

    @Column(name = "product_id")
    private Long productId;

    @Column(name = "promotion_id")
    private Long promotionId;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    protected BroadcastInteraction() {}
}
