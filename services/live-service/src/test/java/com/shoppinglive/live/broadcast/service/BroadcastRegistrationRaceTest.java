package com.shoppinglive.live.broadcast.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import com.shoppinglive.live.broadcast.dto.BroadcastInput;
import com.shoppinglive.live.broadcast.entity.Broadcast;
import com.shoppinglive.live.broadcast.repository.BroadcastRepository;
import com.shoppinglive.live.promotion.service.PromotionService;
import com.shoppinglive.live.thumbnail.BroadcastThumbnailService;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;

/** 동시 등록에서 진 쪽이 타는 재조회 경로를 시점에 기대지 않고 고정한다. */
class BroadcastRegistrationRaceTest {
    private final BroadcastRepository repository = mock(BroadcastRepository.class);
    private final BroadcastService service =
            new BroadcastService(
                    repository,
                    mock(BroadcastEventPublisher.class),
                    mock(PromotionService.class),
                    mock(PlatformTransactionManager.class),
                    mock(BroadcastThumbnailService.class));
    private final BroadcastInput input =
            new BroadcastInput(
                    "방송",
                    Instant.parse("2026-01-01T00:00:00Z"),
                    "arn:aws:ivs:channel/race",
                    "https://example.live-video.net/race.m3u8");

    @Test
    @DisplayName("유일 제약 충돌 뒤 재조회에서도 다른 판매자의 방송은 돌려주지 않고 409 다")
    void losingRaceNeverReturnsAnotherSellersBroadcast() {
        when(repository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        when(repository.findByRequestKey("key")).thenReturn(Optional.empty());
        Broadcast winner = service.register("seller-a", "key", input);

        when(repository.saveAndFlush(any()))
                .thenThrow(new DataIntegrityViolationException("request_key"));
        when(repository.findByRequestKey("key")).thenReturn(Optional.empty(), Optional.of(winner));
        assertThatThrownBy(() -> service.register("seller-b", "key", input))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        rejected -> assertThat(rejected.errorCode()).isEqualTo(ErrorCode.CONFLICT));

        when(repository.findByRequestKey("key")).thenReturn(Optional.empty(), Optional.of(winner));
        assertThat(service.register("seller-a", "key", input)).isSameAs(winner);
    }
}
