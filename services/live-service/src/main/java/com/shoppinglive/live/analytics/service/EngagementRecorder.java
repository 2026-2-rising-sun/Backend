package com.shoppinglive.live.analytics.service;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.live.analytics.dto.InteractionInput;
import com.shoppinglive.live.analytics.entity.InteractionType;
import com.shoppinglive.live.broadcast.entity.Broadcast;
import com.shoppinglive.live.broadcast.entity.BroadcastStatus;
import com.shoppinglive.live.broadcast.repository.BroadcastProductRepository;
import com.shoppinglive.live.broadcast.repository.BroadcastRepository;
import com.shoppinglive.live.promotion.repository.BroadcastPromotionRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 시청 분·화면 상호작용·쿠폰 발급을 분석 테이블에 남긴다. 방송 ID 단위 분석은 DB SQL 로 하고 지표 라벨에는 넣지 않는다. */
@Service
public class EngagementRecorder {
    static final String WRITE_FAILURES = "shoppinglive.live.analytics.write.failures";
    private static final Logger log = LoggerFactory.getLogger(EngagementRecorder.class);
    private static final String INSERT_INTERACTION =
            """
            INSERT INTO broadcast_interaction
                (broadcast_id, viewer_id, member_id, type, product_id, promotion_id, occurred_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """;

    private final BroadcastRepository broadcasts;
    private final BroadcastProductRepository products;
    private final BroadcastPromotionRepository promotions;
    private final JdbcTemplate jdbc;
    private final MeterRegistry meters;

    public EngagementRecorder(
            BroadcastRepository broadcasts,
            BroadcastProductRepository products,
            BroadcastPromotionRepository promotions,
            JdbcTemplate jdbc,
            MeterRegistry meters) {
        this.broadcasts = broadcasts;
        this.products = products;
        this.promotions = promotions;
        this.jdbc = jdbc;
        this.meters = meters;
    }

    /** heartbeat 집계가 끝난 뒤 부른다. 분석 기록 실패가 시청자 수 응답을 바꾸지 않도록 예외를 밖으로 내지 않는다. */
    public void recordWatchMinute(long broadcastId, UUID viewerId, String memberId) {
        try {
            Instant now = Instant.now();
            Instant startedAt =
                    broadcasts.findById(broadcastId).map(b -> b.getStartedAt()).orElse(null);
            if (startedAt == null) return;
            // pod 시계가 시작 시각보다 조금 늦게 가도 시작 분으로 남긴다.
            long minuteOffset = Math.max(0, Duration.between(startedAt, now).toMinutes());
            jdbc.update(
                    """
                    INSERT INTO viewer_watch_minute
                        (broadcast_id, viewer_id, minute_offset, member_id, recorded_at)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT DO NOTHING
                    """,
                    broadcastId,
                    viewerId,
                    (int) minuteOffset,
                    memberId,
                    timestamp(now));
        } catch (RuntimeException failure) {
            writeFailed("watch_minute", failure);
        }
    }

    /**
     * 시청 화면이 보낸 노출·클릭·닫기와 입장·공유·알림 설정. 상품·프로모션은 이 방송에 속한 것만 받는다. 상품 노출·클릭은 깔때기와 결제 귀속의 근거라 LIVE 방송만
     * 저장하고, 예정·종료 화면의 요청은 검증 뒤 저장 없이 접수한다.
     */
    public void recordInteraction(long broadcastId, String memberId, InteractionInput input) {
        InteractionType type = input.type();
        if (type == InteractionType.PROMOTION_CLAIM)
            throw new BusinessException(ErrorCode.INVALID_REQUEST, "쿠폰 발급 기록은 서버만 남길 수 있습니다.");
        Broadcast broadcast =
                broadcasts
                        .findById(broadcastId)
                        .orElseThrow(
                                () -> new BusinessException(ErrorCode.NOT_FOUND, "방송을 찾을 수 없습니다."));
        if (type.isProduct()) {
            if (input.productId() == null || input.promotionId() != null)
                throw new BusinessException(
                        ErrorCode.INVALID_REQUEST, "상품 상호작용에는 productId만 보내야 합니다.");
            if (products.findByBroadcastIdAndProductId(broadcastId, input.productId()).isEmpty())
                throw new BusinessException(ErrorCode.NOT_FOUND, "방송에 연결된 상품을 찾을 수 없습니다.");
        } else if (type.isPromotion()) {
            if (input.promotionId() == null || input.productId() != null)
                throw new BusinessException(
                        ErrorCode.INVALID_REQUEST, "프로모션 상호작용에는 promotionId만 보내야 합니다.");
            if (promotions.findByIdAndBroadcastId(input.promotionId(), broadcastId).isEmpty())
                throw new BusinessException(ErrorCode.NOT_FOUND, "프로모션을 찾을 수 없습니다.");
        } else {
            if (input.productId() != null || input.promotionId() != null)
                throw new BusinessException(
                        ErrorCode.INVALID_REQUEST, "방송 상호작용에는 productId·promotionId를 보내지 않습니다.");
            if (type.requiresMember() && memberId == null)
                throw new BusinessException(ErrorCode.INVALID_REQUEST, "알림 설정 기록은 로그인 회원만 남깁니다.");
        }
        if (type.isProduct() && broadcast.getStatus() != BroadcastStatus.LIVE) return;
        try {
            jdbc.update(
                    INSERT_INTERACTION,
                    broadcastId,
                    input.viewerId(),
                    memberId,
                    type.name(),
                    input.productId(),
                    input.promotionId(),
                    timestamp(Instant.now()));
        } catch (DataAccessException failure) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "상호작용을 기록하지 못했습니다.");
        }
    }

    /** 쿠폰 발급 성공 뒤 부른다. 발급 응답은 이미 정해졌으므로 기록 실패는 지표로만 남긴다. */
    public void recordPromotionClaim(long broadcastId, long promotionId, String memberId) {
        try {
            jdbc.update(
                    INSERT_INTERACTION,
                    broadcastId,
                    null,
                    memberId,
                    InteractionType.PROMOTION_CLAIM.name(),
                    null,
                    promotionId,
                    timestamp(Instant.now()));
        } catch (RuntimeException failure) {
            writeFailed("promotion_claim", failure);
        }
    }

    private void writeFailed(String kind, RuntimeException failure) {
        meters.counter(WRITE_FAILURES, "kind", kind).increment();
        log.warn("분석 기록 실패 kind={} type={}", kind, failure.getClass().getSimpleName());
    }

    static OffsetDateTime timestamp(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
