package com.shoppinglive.live.broadcast.service;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.live.broadcast.dto.BroadcastInput;
import com.shoppinglive.live.broadcast.dto.BroadcastPatchInput;
import com.shoppinglive.live.broadcast.dto.BroadcastResponse;
import com.shoppinglive.live.broadcast.entity.Broadcast;
import com.shoppinglive.live.broadcast.entity.BroadcastStatus;
import com.shoppinglive.live.broadcast.repository.BroadcastRepository;
import com.shoppinglive.live.promotion.service.PromotionService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class BroadcastService {
    private static final int MAX_PAGE_SIZE = 100;

    private final BroadcastRepository repository;
    private final com.shoppinglive.live.thumbnail.BroadcastThumbnailService thumbnails;
    private final BroadcastEventPublisher events;
    private final PromotionService promotions;
    private final TransactionTemplate transaction;

    public BroadcastService(
            final BroadcastRepository repository,
            final BroadcastEventPublisher events,
            final PromotionService promotions,
            final PlatformTransactionManager manager,
            final com.shoppinglive.live.thumbnail.BroadcastThumbnailService thumbnails) {
        this.thumbnails = thumbnails;
        this.repository = repository;
        this.events = events;
        this.promotions = promotions;
        this.transaction = new TransactionTemplate(manager);
    }

    /** 등록한 판매자가 소유자다. 같은 등록 키를 다른 판매자가 쓰면 남의 방송을 돌려주지 않고 409 다. */
    public Broadcast register(final String sellerId, final String key, final BroadcastInput input) {
        final String fingerprint = fingerprint(input);
        final Broadcast existing = repository.findByRequestKey(key).orElse(null);
        if (existing != null) {
            return replay(existing, sellerId, fingerprint);
        }
        thumbnails.assertOwned(input.thumbnailId());
        try {
            // 등록 이벤트는 같은 트랜잭션의 outbox 에 남긴다. 같은 키 동시 등록에서 진 쪽은
            // 롤백되므로 이벤트도 남지 않고, 위 재조회 경로(멱등 재응답)는 이벤트를 내지 않는다.
            return transaction.execute(
                    status -> {
                        final Broadcast saved =
                                repository.saveAndFlush(
                                        new Broadcast(
                                                key,
                                                fingerprint,
                                                input.title(),
                                                input.scheduledAt(),
                                                input.channelArn(),
                                                input.playbackUrl(),
                                                sellerId));
                        saved.metadata(input.hostName(), input.description(), input.thumbnailId());
                        events.scheduled(saved);
                        return saved;
                    });
        } catch (DataIntegrityViolationException exception) {
            return repository
                    .findByRequestKey(key)
                    .map(found -> replay(found, sellerId, fingerprint))
                    .orElseThrow(() -> exception);
        }
    }

    @Transactional
    public Broadcast edit(final long id, final long version, final BroadcastPatchInput input) {
        final Broadcast broadcast = get(id);
        if (input.channelArn() == null ^ input.playbackUrl() == null) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST, "channelArn과 playbackUrl은 함께 변경해야 합니다.");
        }
        final String titleBefore = broadcast.getTitle();
        final java.time.Instant scheduledAtBefore = broadcast.getScheduledAt();
        broadcast.edit(
                version,
                patched("title", input.title(), broadcast.getTitle()),
                patched("scheduledAt", input.scheduledAt(), broadcast.getScheduledAt()),
                patched("channelArn", input.channelArn(), broadcast.getChannelArn()),
                patched("playbackUrl", input.playbackUrl(), broadcast.getPlaybackUrl()));
        String thumbnailId =
                patched(
                        "thumbnailId",
                        input.thumbnailId(),
                        broadcast.getThumbnailId() == null ? "" : broadcast.getThumbnailId());
        // 소유자 없는 기존 방송은 공동 관리하므로 이미 연결된 이미지는 업로더를 묻지 않고, 새로 연결하는 이미지만 검사한다.
        if (input.thumbnailId() != null
                && !java.util.Objects.equals(thumbnailId, broadcast.getThumbnailId())) {
            thumbnails.assertOwned(thumbnailId);
        }
        broadcast.metadata(
                patched("hostName", input.hostName(), broadcast.getHostName()),
                patched("description", input.description(), broadcast.getDescription()),
                thumbnailId);
        repository.flush();
        // 알림 서비스가 "시작 임박" 시각을 다시 계산할 수 있게, 알림에 쓰는 제목·예정 시각이 바뀔 때만 낸다.
        // 송출 정보(채널·playback URL)만 바뀐 경우에는 알림 상태가 바뀌지 않으므로 내지 않는다.
        if (!titleBefore.equals(broadcast.getTitle())
                || !scheduledAtBefore.equals(broadcast.getScheduledAt())) {
            events.scheduled(broadcast);
        }
        return broadcast;
    }

    /** 생략(null)은 기존 값 유지, 명시적 null(Optional.empty)은 거절. */
    private static <T> T patched(
            final String field, final java.util.Optional<T> given, final T current) {
        if (given == null) {
            return current;
        }
        return given.orElseThrow(
                () ->
                        new BusinessException(
                                ErrorCode.INVALID_REQUEST, field + "에 null을 지정할 수 없습니다."));
    }

    /**
     * 관리 목록. 외부(Shopping/Commerce/IVS) 호출 없이 방송 기본정보만 읽는다. 정렬은 repository 쿼리가 상태별로 고정하므로 호출자가 바꿀 수
     * 없다.
     */
    @Transactional(readOnly = true)
    public Page<BroadcastResponse> list(
            final String sellerId, final BroadcastStatus status, final int page, final int size) {
        if (page < 0 || size < 1) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST, "page는 0 이상, size는 1 이상이어야 합니다.");
        }
        final Pageable pageable = PageRequest.of(page, Math.min(size, MAX_PAGE_SIZE));
        final Page<Broadcast> found =
                switch (status) {
                    case null -> repository.findManageable(sellerId, pageable);
                    case PREPARING -> repository.findManageablePreparing(sellerId, pageable);
                    case LIVE -> repository.findManageableLive(sellerId, pageable);
                    case ENDED -> repository.findManageableEnded(sellerId, pageable);
                };
        return found.map(BroadcastResponse::from);
    }

    /** 종료는 짧은 트랜잭션의 원자적 상태 전이다. 외부 호출을 하지 않고 이벤트는 outbox 에 기록한다. */
    @Transactional
    public Broadcast end(final long id) {
        final Broadcast broadcast =
                repository
                        .findForLikeUpdate(id)
                        .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        // DB timestamp 컬럼은 마이크로초 정밀도라, 저장 전에 맞춰 잘라낸다(#65 start()와 동일 이유).
        final boolean transitioned =
                broadcast.end(java.time.Instant.now().truncatedTo(ChronoUnit.MICROS));
        repository.flush();
        // SSE 종료 신호(BroadcastEndNotifier)와 달리 다른 서비스로 가는 이벤트는 유실되면 안 되므로
        // 같은 트랜잭션의 outbox 에 남긴다. 반복 종료는 전이가 없어 기록하지 않는다.
        if (transitioned) {
            final java.util.List<Long> closedPromotionIds =
                    promotions.closeAllForEndedBroadcast(id, broadcast.getEndedAt());
            events.ended(broadcast, closedPromotionIds);
        }
        return broadcast;
    }

    /**
     * 판매자 관리 API 는 모두 이 검사를 먼저 거친다. 남의 방송은 존재를 드러내지 않도록 없는 방송과 같은 404 다. 소유자는 바뀌지 않으므로 이후 변경 트랜잭션
     * 밖에서 확인해도 된다.
     */
    public void requireManageable(final long id, final String sellerId) {
        repository
                .findById(id)
                .filter(broadcast -> broadcast.manageableBy(sellerId))
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "방송을 찾을 수 없습니다."));
    }

    @Transactional(readOnly = true)
    public Broadcast get(final long id) {
        return repository
                .findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private Broadcast replay(
            final Broadcast broadcast, final String sellerId, final String fingerprint) {
        if (!broadcast.manageableBy(sellerId) || !broadcast.getFingerprint().equals(fingerprint)) {
            throw new BusinessException(ErrorCode.CONFLICT, "같은 등록 키에 다른 요청을 사용할 수 없습니다.");
        }
        return broadcast;
    }

    private static String metadataFingerprint(BroadcastInput input) {
        String[] values = {input.hostName(), input.description(), input.thumbnailId()};
        if (java.util.Arrays.stream(values).allMatch(value -> value == null || value.isEmpty()))
            return "";
        StringBuilder result = new StringBuilder("|metadata|");
        for (String value : values) {
            String normalized = value == null ? "" : value;
            result.append(normalized.length()).append(':').append(normalized);
        }
        return result.toString();
    }

    private String fingerprint(final BroadcastInput input) {
        try {
            final String normalized =
                    input.title()
                            + "|"
                            + input.scheduledAt()
                            + "|"
                            + input.channelArn()
                            + "|"
                            + input.playbackUrl()
                            + metadataFingerprint(input);
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
