package com.shoppinglive.commercecore.refund.service;

import com.shoppinglive.commercecore.refund.entity.RefundRequest;
import com.shoppinglive.commercecore.refund.entity.RefundStatus;
import com.shoppinglive.commercecore.refund.repository.RefundRequestRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 환불됐을 수도 있으므로 실패로 바꾸지 않고, 사람이 확인하도록 로그만 남긴다. */
@Component
@RequiredArgsConstructor
@Slf4j
class PendingRefundScheduler {
    // Payment가 24시간 동안 자동으로 다시 시도하므로 그보다 길게 기다린다.
    private static final Duration RESULT_LIMIT = Duration.ofHours(25);

    private final RefundRequestRepository refundRequestRepository;

    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    void warnOverdueRefunds() {
        Instant createdBefore = refundRequestRepository.databaseTime().minus(RESULT_LIMIT);
        refundRequestRepository
                .findFirstByStatusAndCreatedAtBeforeOrderById(RefundStatus.PENDING, createdBefore)
                .map(RefundRequest::getId)
                .ifPresent(
                        oldestRequestId ->
                                log.warn(
                                        "환불 결과가 25시간 넘게 오지 않음. 건수={}, 가장 오래된 환불 요청={}",
                                        refundRequestRepository.countByStatusAndCreatedAtBefore(
                                                RefundStatus.PENDING, createdBefore),
                                        oldestRequestId));
    }
}
